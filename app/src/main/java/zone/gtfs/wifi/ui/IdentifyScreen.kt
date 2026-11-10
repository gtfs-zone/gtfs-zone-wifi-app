package zone.gtfs.wifi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import zone.gtfs.wifi.R
import zone.gtfs.wifi.transitous.Candidate
import zone.gtfs.wifi.transitous.StopPlace
import zone.gtfs.wifi.transitous.StopTime

/** "What are you on?": ranked vehicles, nearby departures, a station, or later. */
@Composable
fun IdentifyScreen(
    vm: IdentifyViewModel,
    onPicked: () -> Unit,
    onStation: () -> Unit,
    onLater: () -> Unit,
) {
    val candidates by vm.candidates.collectAsState()
    val departures by vm.departures.collectAsState()
    val picking by vm.picking.collectAsState()
    val ended by vm.ended.collectAsState()
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.what_are_you_on), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (ended) R.string.identify_from_trace else R.string.identify_live),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onStation) { Text(stringResource(R.string.at_station)) }
                    OutlinedButton(onClick = onLater) { Text(stringResource(R.string.decide_later)) }
                }
                if (picking.loading) CircularProgressIndicator()
                picking.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        item { Header(stringResource(R.string.vehicles_near)) }
        loadable(candidates, vm::refresh, R.string.no_vehicles, { it.isEmpty() }) { list ->
            items(list, key = { "c" + it.tripId }) { c -> ListRow(c.label(), c.detail()) { vm.pick(c.tripId, onPicked) } }
        }
        val deps = departures
        if (!ended && (deps.loading || deps.error != null || deps.value != null)) {
            item { Header(deps.value?.first?.let { stringResource(R.string.departures_from, it) } ?: stringResource(R.string.departures)) }
            loadable(deps, vm::refresh, R.string.no_departures, { it?.second.isNullOrEmpty() }) { value ->
                val list = value?.second.orEmpty()
                items(list, key = { "d" + it.tripId }) { d ->
                    ListRow(d.label(), listOfNotNull(d.agencyName, d.place.track?.let { stringResource(R.string.track, it) }).joinToString(", ")) {
                        vm.pick(d.tripId, onPicked)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** Rows for [state]: a spinner, an error with retry, [empty] or [content]. */
private fun <T> LazyListScope.loadable(
    state: Loadable<T>,
    onRetry: () -> Unit,
    empty: Int,
    isEmpty: (T) -> Boolean,
    content: LazyListScope.(T) -> Unit,
) {
    when {
        state.loading -> item { CircularProgressIndicator(Modifier.padding(16.dp)) }
        state.error != null -> item {
            Column(Modifier.padding(16.dp)) {
                Text(state.error, color = MaterialTheme.colorScheme.error)
                Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
        }
        state.value == null || isEmpty(state.value) -> item { Text(stringResource(empty), Modifier.padding(16.dp)) }
        else -> content(state.value)
    }
}

private fun Candidate.label() = listOfNotNull(displayName, segment.mode?.lowercase()?.replace('_', ' ')).joinToString("  ")

private fun Candidate.detail() =
    "${segment.from.name} to ${segment.to.name}, ${clockTime(segment.departure)} to ${clockTime(segment.arrival)}, ${distanceM.toInt()} m"

private fun StopTime.label() = listOfNotNull(clockTime(place.departure ?: place.scheduledDeparture), routeName, headsign)
    .joinToString("  ")

/** "Where are you getting off?", with "not sure" as the default. */
@Composable
fun AlightScreen(vm: AlightViewModel, onDone: () -> Unit) {
    val state by vm.stops.collectAsState()
    val title by vm.title.collectAsState()
    Column {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.pick_alighting), style = MaterialTheme.typography.titleLarge)
            Button(onClick = { vm.pick(null, onDone) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.not_sure))
            }
        }
        LoadableView(state, onRetry = {}) { stops: List<StopPlace> ->
            LazyColumn(Modifier.weight(1f)) {
                items(stops, key = { it.stopId ?: it.name }) { s ->
                    ListRow(s.name, clockTime(s.arrival ?: s.scheduledArrival)) { vm.pick(s.stopId, onDone) }
                }
            }
        }
    }
}
