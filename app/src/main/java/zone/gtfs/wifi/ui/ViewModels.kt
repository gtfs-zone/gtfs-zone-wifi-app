package zone.gtfs.wifi.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import zone.gtfs.wifi.Config
import zone.gtfs.wifi.WifiApp
import zone.gtfs.wifi.data.SessionEntity
import zone.gtfs.wifi.data.SessionState
import zone.gtfs.wifi.record.RecordingService
import zone.gtfs.wifi.session.Reports
import zone.gtfs.wifi.session.StationChecklist
import zone.gtfs.wifi.session.sessionJson
import zone.gtfs.wifi.data.SubmitResult
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.transitous.Candidate
import zone.gtfs.wifi.transitous.MapStop
import zone.gtfs.wifi.transitous.StopPlace
import zone.gtfs.wifi.transitous.StopTime
import zone.gtfs.wifi.transitous.mergeRankings
import zone.gtfs.wifi.transitous.rankCandidates
import zone.gtfs.wifi.transitous.recentHeading
import zone.gtfs.wifi.transitous.stopsAhead
import zone.gtfs.wifi.transitous.toPlace
import zone.gtfs.wifi.transitous.traceProbes
import zone.gtfs.wifi.upload.Uploads

private val Application.wifi get() = this as WifiApp

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    val sessions: StateFlow<List<SessionEntity>> =
        app.wifi.sessions.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun uploadNow() = Uploads.now(getApplication())

    /** Starts recording at once; the vehicle is asked for afterwards. */
    fun start(onStarted: (String) -> Unit) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val s = app.wifi.sessions.startUnidentified()
            RecordingService.start(app, s.id)
            onStarted(s.id)
        }
    }

    fun delete(id: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            if (app.wifi.sessions.get(id)?.state == SessionState.RECORDING) {
                app.wifi.sessions.end(id)
                RecordingService.stop(app)
            }
            app.wifi.sessions.delete(id)
        }
    }
}

/** Loading state of one step. */
data class Loadable<T>(val loading: Boolean = false, val value: T? = null, val error: String? = null)

private fun Exception.text() = message ?: javaClass.simpleName

/** Where the rider is for session [id]: its latest sample, else a fresh fix. */
private suspend fun whereNow(app: Application, id: String): Pair<LatLon, Instant>? {
    app.wifi.sessions.recentSamples(id, 1).lastOrNull()
        ?.takeIf { System.currentTimeMillis() - it.t <= Config.CANDIDATE_REFRESH_MS * 2 }
        ?.let { return LatLon(it.lat, it.lon) to Instant.ofEpochMilli(it.t) }
    return currentLocation(app)?.let { it to Instant.now() }
}

/** Stops near session [id]'s position, for picking a station. */
class StopsViewModel(app: Application, private val id: String) : AndroidViewModel(app) {
    private val _stops = MutableStateFlow(Loadable<List<MapStop>>())
    val stops = _stops.asStateFlow()

    fun load() {
        val app = getApplication<Application>()
        _stops.value = Loadable(loading = true)
        viewModelScope.launch {
            _stops.value = try {
                val at = app.wifi.sessions.recentSamples(id, 1).lastOrNull()?.let { LatLon(it.lat, it.lon) }
                    ?: currentLocation(app)
                    ?: error("No location fix yet")
                Loadable(value = app.wifi.transitous.nearbyStops(at, Config.NEARBY_STOPS_RADIUS_M))
            } catch (e: Exception) {
                Loadable(error = e.text())
            }
        }
    }

    /** Makes the session a station session at [stop]. */
    fun pick(stop: MapStop, onDone: () -> Unit) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            app.wifi.sessions.setStation(id, stop.toPlace())
            onDone()
        }
    }
}

/** "What are you on?" for session [id]. */
class IdentifyViewModel(app: Application, private val id: String) : AndroidViewModel(app) {
    private val _candidates = MutableStateFlow(Loadable<List<Candidate>>(loading = true))
    val candidates = _candidates.asStateFlow()

    /** Departures in the next 30 min from a stop within 150 m, with the stop's name. */
    private val _departures = MutableStateFlow(Loadable<Pair<String, List<StopTime>>?>())
    val departures = _departures.asStateFlow()

    private val _picking = MutableStateFlow(Loadable<Unit>())
    val picking = _picking.asStateFlow()

    /** True once the session has ended: candidates come from the whole trace. */
    private val _ended = MutableStateFlow(false)
    val ended = _ended.asStateFlow()

    private var loop: Job? = null
    private var departuresStop: String? = null

    init {
        refresh()
    }

    fun refresh() {
        loop?.cancel()
        loop = viewModelScope.launch {
            val app = getApplication<Application>()
            val s = app.wifi.sessions.get(id) ?: return@launch
            if (s.state != SessionState.RECORDING) {
                _ended.value = true
                fromTrace(app)
                return@launch
            }
            while (isActive) {
                live(app)
                delay(Config.CANDIDATE_REFRESH_MS)
                if (app.wifi.sessions.get(id)?.state != SessionState.RECORDING) {
                    _ended.value = true
                    fromTrace(app)
                    return@launch
                }
            }
        }
    }

    private suspend fun live(app: Application) {
        val transitous = app.wifi.transitous
        try {
            val (at, time) = whereNow(app, id) ?: error("No location fix yet")
            val heading = recentHeading(app.wifi.sessions.recentSamples(id, 12))
            _candidates.value = Loadable(value = rankCandidates(transitous.tripsNear(at, time), at, heading, time))
            departuresNear(app, at)
        } catch (e: Exception) {
            if (_candidates.value.value == null) _candidates.value = Loadable(error = e.text())
        }
    }

    private suspend fun departuresNear(app: Application, at: LatLon) {
        val transitous = app.wifi.transitous
        try {
            val stop = transitous.nearbyStops(at, Config.STOP_NEAR_M).firstOrNull()
            if (stop == null) {
                departuresStop = null
                _departures.value = Loadable(value = null)
                return
            }
            if (stop.stopId == departuresStop && _departures.value.value != null) return
            val until = System.currentTimeMillis() + Config.DEPARTURES_AHEAD_MS
            val list = transitous.departures(stop.stopId).filter { d ->
                val t = d.place.departure ?: d.place.scheduledDeparture
                t == null || runCatching { Instant.parse(t).toEpochMilli() <= until }.getOrDefault(true)
            }
            departuresStop = stop.stopId
            _departures.value = Loadable(value = stop.name to list)
        } catch (e: Exception) {
            _departures.value = Loadable(error = e.text())
        }
    }

    private suspend fun fromTrace(app: Application) {
        _departures.value = Loadable()
        _candidates.value = Loadable(loading = true)
        _candidates.value = try {
            val probes = traceProbes(app.wifi.sessions.samples(id))
            if (probes.isEmpty()) error("No samples recorded")
            val rankings = probes.map { p ->
                rankCandidates(app.wifi.transitous.tripsNear(p.at, p.time), p.at, p.heading, p.time)
            }
            Loadable(value = mergeRankings(rankings))
        } catch (e: Exception) {
            Loadable(error = e.text())
        }
    }

    /** Fetches the trip and stores it as the session's vehicle. */
    fun pick(tripId: String, onDone: () -> Unit) {
        val app = getApplication<Application>()
        _picking.value = Loadable(loading = true)
        viewModelScope.launch {
            _picking.value = try {
                app.wifi.sessions.setVehicle(id, app.wifi.transitous.trip(tripId))
                onDone()
                Loadable()
            } catch (e: Exception) {
                Loadable(error = e.text())
            }
        }
    }
}

/** "Where are you getting off?" for session [id]. */
class AlightViewModel(app: Application, private val id: String) : AndroidViewModel(app) {
    private val _stops = MutableStateFlow(Loadable<List<StopPlace>>(loading = true))
    val stops = _stops.asStateFlow()
    private val _title = MutableStateFlow("")
    val title = _title.asStateFlow()

    init {
        viewModelScope.launch {
            val repo = getApplication<Application>().wifi.sessions
            val s = repo.get(id)
            val leg = s?.let(repo::leg)
            if (s == null || leg == null) {
                _stops.value = Loadable(error = "No vehicle picked")
                return@launch
            }
            _title.value = s.title
            // While recording, stops ahead of the rider; after, those after the first sample.
            val sample = if (s.state == SessionState.RECORDING) {
                repo.recentSamples(id, 1).lastOrNull()
            } else {
                repo.samples(id).firstOrNull()
            }
            _stops.value = Loadable(value = stopsAhead(leg, sample?.let { LatLon(it.lat, it.lon) }))
        }
    }

    fun pick(stopId: String?, onDone: () -> Unit) {
        val app = getApplication<Application>()
        app.wifi.scope.launch {
            app.wifi.sessions.setAlighting(id, stopId)
            launch(Dispatchers.Main) { onDone() }
        }
    }
}

class SessionViewModel(app: Application, val id: String) : AndroidViewModel(app) {
    private val repo = app.wifi.sessions
    private fun <T> Flow<T>.state(initial: T) =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val session = repo.observe(id).state(null)
    val sampleCount = repo.observeSampleCount(id).state(0)
    val lastSample = repo.observeLastSample(id).state(null)
    val lastNetTest = repo.observeLastNetTest(id).state(null)

    private val _reports = MutableStateFlow(Reports.EMPTY)
    val reports = _reports.asStateFlow()
    private val _checklist = MutableStateFlow(StationChecklist.EMPTY)
    val checklist = _checklist.asStateFlow()

    init {
        viewModelScope.launch {
            val s = repo.get(id) ?: return@launch
            s.reportsJson?.let { _reports.value = sessionJson.decodeFromString(it) }
            s.checklistJson?.let { _checklist.value = sessionJson.decodeFromString(it) }
        }
    }

    fun setReports(change: (Reports) -> Reports) {
        _reports.update(change)
        val r = _reports.value
        getApplication<Application>().wifi.scope.launch { repo.setReports(id, r) }
    }

    fun setChecklist(change: (StationChecklist) -> StationChecklist) {
        _checklist.update(change)
        val c = _checklist.value
        getApplication<Application>().wifi.scope.launch { repo.setChecklist(id, c) }
    }

    fun end() {
        val app = getApplication<Application>()
        app.wifi.scope.launch {
            repo.end(id)
            RecordingService.stop(app)
        }
    }

    /** The last submit's result when it did not queue. */
    private val _submitError = MutableStateFlow<SubmitResult?>(null)
    val submitError = _submitError.asStateFlow()

    fun setDetails(carNumber: String, travelClass: String) {
        val app = getApplication<Application>()
        val car = carNumber.trim().takeIf { it.isNotEmpty() }
        val cls = travelClass.trim().takeIf { it.isNotEmpty() }
        app.wifi.scope.launch { repo.setDetails(id, car, cls) }
    }

    fun submit(onDone: () -> Unit) {
        val app = getApplication<Application>()
        app.wifi.scope.launch {
            when (repo.get(id)?.kind) {
                "trip" -> repo.setReports(id, _reports.value)
                "station" -> repo.setChecklist(id, _checklist.value)
            }
            val result = repo.submit(id)
            if (result == SubmitResult.QUEUED) {
                Uploads.schedule(app)
                launch(Dispatchers.Main) { onDone() }
            } else {
                _submitError.value = result
            }
        }
    }

    /** Name of the rider's alighting pick, from the stored leg. */
    fun alightingName(s: SessionEntity): String? =
        s.alightingStopId?.let { stop -> repo.leg(s)?.stops?.firstOrNull { it.stopId == stop }?.name }

    fun clearSubmitError() {
        _submitError.value = null
    }
}
