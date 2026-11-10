package zone.gtfs.wifi.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import android.app.Application
import zone.gtfs.wifi.R

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                App()
            }
        }
    }
}

private object Routes {
    const val HOME = "home"
    const val PERMISSIONS = "permissions"
    const val IDENTIFY = "identify/{id}"
    const val ALIGHT = "alight/{id}"
    const val STATION = "station/{id}"
    const val SESSION = "session/{id}"
    const val SETTINGS = "settings"
    fun session(id: String) = "session/$id"
    fun identify(id: String) = "identify/$id"
    fun alight(id: String) = "alight/$id"
    fun station(id: String) = "station/$id"
}

private val NavBackStackEntry.sessionId get() = arguments?.getString("id")

/** A view model for one session, created with its id. */
@Composable
private inline fun <reified VM : ViewModel> sessionViewModel(id: String, crossinline create: (Application, String) -> VM): VM =
    viewModel(key = VM::class.java.name + id) { create(get(ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY)!!, id) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val atHome = entry?.destination?.route == Routes.HOME
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                navigationIcon = {
                    if (!atHome) IconButton(onClick = { nav.popBackStack() }) { Text("<") }
                },
                actions = {
                    if (atHome) TextButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Text(stringResource(R.string.sessions)) }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            NavHost(nav, startDestination = Routes.HOME) {
                composable(Routes.HOME) {
                    HomeScreen(
                        viewModel(),
                        onPermissions = { nav.navigate(Routes.PERMISSIONS) },
                        onStarted = { id ->
                            nav.navigate(Routes.session(id))
                            nav.navigate(Routes.identify(id))
                        },
                        onOpen = { nav.navigate(Routes.session(it)) },
                    )
                }
                composable(Routes.PERMISSIONS) { PermissionsScreen { nav.popBackStack() } }
                composable(Routes.IDENTIFY) { e ->
                    val id = e.sessionId ?: return@composable
                    IdentifyScreen(
                        sessionViewModel(id, ::IdentifyViewModel),
                        onPicked = { nav.navigate(Routes.alight(id)) { popUpTo(Routes.SESSION) } },
                        onStation = { nav.navigate(Routes.station(id)) { popUpTo(Routes.SESSION) } },
                        onLater = { nav.popBackStack(Routes.SESSION, false) },
                    )
                }
                composable(Routes.ALIGHT) { e ->
                    val id = e.sessionId ?: return@composable
                    AlightScreen(sessionViewModel(id, ::AlightViewModel)) { nav.popBackStack(Routes.SESSION, false) }
                }
                composable(Routes.STATION) { e ->
                    val id = e.sessionId ?: return@composable
                    val vm = sessionViewModel(id, ::StopsViewModel)
                    NearbyStops(vm) { stop -> vm.pick(stop) { nav.popBackStack(Routes.SESSION, false) } }
                }
                composable(Routes.SESSION) { e ->
                    val id = e.sessionId ?: return@composable
                    val home: HomeViewModel = viewModel()
                    SessionScreen(
                        sessionViewModel(id, ::SessionViewModel),
                        onIdentify = { nav.navigate(Routes.identify(id)) },
                        onAlight = { nav.navigate(Routes.alight(id)) },
                        onSubmitted = { nav.popBackStack(Routes.HOME, false) },
                        onDelete = {
                            home.delete(id)
                            nav.popBackStack(Routes.HOME, false)
                        },
                    )
                }
                composable(Routes.SETTINGS) { SettingsScreen(viewModel()) { nav.navigate(Routes.session(it)) } }
            }
        }
    }
}
