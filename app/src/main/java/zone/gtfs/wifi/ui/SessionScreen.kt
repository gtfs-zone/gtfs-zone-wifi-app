package zone.gtfs.wifi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import zone.gtfs.wifi.R
import zone.gtfs.wifi.data.NetTestEntity
import zone.gtfs.wifi.data.SampleEntity
import zone.gtfs.wifi.data.SessionEntity
import zone.gtfs.wifi.data.SessionState
import zone.gtfs.wifi.data.SubmitResult
import zone.gtfs.wifi.session.Reports
import zone.gtfs.wifi.session.StationChecklist

private val yesNo = listOf(true, false)

@Composable
private fun yesNoNames(): (Boolean) -> String {
    val yes = stringResource(R.string.yes)
    val no = stringResource(R.string.no)
    return { if (it) yes else no }
}

@Composable
fun SessionScreen(
    vm: SessionViewModel,
    onIdentify: () -> Unit,
    onAlight: () -> Unit,
    onSubmitted: () -> Unit,
    onDelete: () -> Unit,
) {
    val session by vm.session.collectAsState()
    val count by vm.sampleCount.collectAsState()
    val sample by vm.lastSample.collectAsState()
    val test by vm.lastNetTest.collectAsState()
    val submitError by vm.submitError.collectAsState()
    val s = session ?: return
    val editable = s.state == SessionState.RECORDING || s.state == SessionState.ENDED
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(sessionTitle(s), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.started_at, dateTime(s.startedAt)), style = MaterialTheme.typography.bodySmall)
        if (editable) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(R.string.samples_count, count))
                    Text(sampleLine(sample))
                    Text(netTestLine(test))
                }
            }
        }
        if (editable) Vehicle(vm, s, onIdentify, onAlight)
        if (s.kind == "trip" && editable) Details(vm, s)
        when (s.kind) {
            "trip" -> ReportsForm(vm, editable)
            "station" -> ChecklistForm(vm, editable)
            else -> ReportsForm(vm, editable)
        }
        submitError?.let { e ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        stringResource(if (e == SubmitResult.NOT_ON_LINE) R.string.not_on_line else R.string.not_identified),
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = {
                        vm.clearSubmitError()
                        onIdentify()
                    }) { Text(stringResource(R.string.pick_vehicle)) }
                }
            }
        }
        when (s.state) {
            SessionState.RECORDING -> Button(onClick = vm::end, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.end_session))
            }
            SessionState.ENDED -> {
                Text(stringResource(R.string.submit_hint), style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { vm.submit(onSubmitted) },
                    enabled = s.kind != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.submit))
                }
            }
            else -> Text(stringResource(R.string.state_line, s.state.name.lowercase(), s.keptSamples ?: 0, s.keptNetTests ?: 0))
        }
        OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.delete_session))
        }
    }
}

@Composable
fun sessionTitle(s: SessionEntity): String = s.title.ifBlank { stringResource(R.string.unidentified) }

/** What the session is on, with a way to pick or change it. */
@Composable
private fun Vehicle(vm: SessionViewModel, s: SessionEntity, onIdentify: () -> Unit, onAlight: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            if (s.kind == null) {
                Text(stringResource(R.string.which_vehicle), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (s.state == SessionState.RECORDING) R.string.which_vehicle_hint else R.string.which_vehicle_trace),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onIdentify) { Text(stringResource(R.string.pick_vehicle)) }
            } else {
                if (s.kind == "trip") {
                    Text(stringResource(R.string.getting_off, remember(s.legJson, s.alightingStopId) { vm.alightingName(s) } ?: stringResource(R.string.not_sure)))
                    TextButton(onClick = onAlight) { Text(stringResource(R.string.change_alighting)) }
                }
                TextButton(onClick = onIdentify) { Text(stringResource(R.string.change_vehicle)) }
            }
        }
    }
}

/** Car number and class, saved as they are typed. */
@Composable
private fun Details(vm: SessionViewModel, s: SessionEntity) {
    var car by rememberSaveable(s.id) { mutableStateOf(s.carNumber.orEmpty()) }
    var travelClass by rememberSaveable(s.id) { mutableStateOf(s.travelClass.orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            car,
            {
                car = it.take(32)
                vm.setDetails(car, travelClass)
            },
            label = { Text(stringResource(R.string.car_number)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            travelClass,
            {
                travelClass = it.take(32)
                vm.setDetails(car, travelClass)
            },
            label = { Text(stringResource(R.string.travel_class)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun sampleLine(s: SampleEntity?): String = when {
    s == null -> stringResource(R.string.no_sample_yet)
    else -> stringResource(
        R.string.sample_line,
        if (s.wifiConnected) (s.wifiSsid ?: "?") + " " + (s.wifiRssi?.let { "$it dBm" } ?: "") else "-",
        s.cellTech?.let { it + " " + (s.cellDbm?.let { d -> "$d dBm" } ?: "") } ?: "-",
        s.acc.toInt(),
    )
}

@Composable
private fun netTestLine(t: NetTestEntity?): String = when {
    t == null -> stringResource(R.string.no_test_yet)
    t.reachable -> stringResource(R.string.test_ok, t.transport, t.latencyMs?.toInt() ?: 0, t.fetchMs?.toInt()?.toString() ?: "-")
    t.captivePortal == true -> stringResource(R.string.test_portal, t.transport)
    else -> stringResource(R.string.test_unreachable, t.transport)
}

@Composable
private fun ReportsForm(vm: SessionViewModel, editable: Boolean) {
    val r by vm.reports.collectAsState()
    val yn = yesNoNames()
    fun set(change: (Reports) -> Reports) { if (editable) vm.setReports(change) }
    Column {
        Text(stringResource(R.string.reports), style = MaterialTheme.typography.titleMedium)
        ChoiceRow(stringResource(R.string.report_outlets), Reports.OUTLETS, r.outlets, { it }) { v -> set { it.copy(outlets = v) } }
        ChoiceRow(stringResource(R.string.report_wifi), Reports.WIFI, r.wifi, { it }) { v -> set { it.copy(wifi = v) } }
        ChoiceRow(stringResource(R.string.report_portal), Reports.PORTAL, r.portal, { it }) { v -> set { it.copy(portal = v) } }
        ChoiceRow(stringResource(R.string.report_data_cap), yesNo, r.dataCap, yn) { v -> set { it.copy(dataCap = v) } }
        ChoiceRow(stringResource(R.string.report_vpn_blocked), yesNo, r.vpnBlocked, yn) { v -> set { it.copy(vpnBlocked = v) } }
    }
}

@Composable
private fun ChecklistForm(vm: SessionViewModel, editable: Boolean) {
    val c by vm.checklist.collectAsState()
    val yn = yesNoNames()
    fun set(change: (StationChecklist) -> StationChecklist) { if (editable) vm.setChecklist(change) }
    @Composable
    fun row(label: Int, value: Boolean?, change: StationChecklist.(Boolean?) -> StationChecklist) =
        ChoiceRow(stringResource(label), yesNo, value, yn) { v -> set { it.change(v) } }
    Column {
        Text(stringResource(R.string.checklist), style = MaterialTheme.typography.titleMedium)
        row(R.string.check_email, c.neededEmail) { copy(neededEmail = it) }
        row(R.string.check_account, c.neededAccount) { copy(neededAccount = it) }
        row(R.string.check_sms, c.neededSms) { copy(neededSms = it) }
        row(R.string.check_checkbox, c.neededCheckbox) { copy(neededCheckbox = it) }
        row(R.string.check_password, c.neededPassword) { copy(neededPassword = it) }
        row(R.string.check_payment, c.neededPayment) { copy(neededPayment = it) }
        row(R.string.check_could_not_connect, c.couldNotConnect) { copy(couldNotConnect = it) }
    }
}
