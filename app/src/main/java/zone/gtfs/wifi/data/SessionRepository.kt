package zone.gtfs.wifi.data

import java.util.UUID
import kotlinx.coroutines.flow.Flow
import zone.gtfs.wifi.BuildConfig
import zone.gtfs.wifi.session.Place
import zone.gtfs.wifi.session.Reports
import zone.gtfs.wifi.session.StationChecklist
import zone.gtfs.wifi.session.Trip
import zone.gtfs.wifi.session.buildSession
import zone.gtfs.wifi.session.sessionJson
import zone.gtfs.wifi.transitous.Leg
import zone.gtfs.wifi.transitous.bracketStops
import zone.gtfs.wifi.transitous.buildTrip

/** What [SessionRepository.submit] did. */
enum class SubmitResult {
    QUEUED,

    /** No vehicle or station picked yet. */
    NOT_IDENTIFIED,

    /** No sample lies on the picked vehicle's line; nothing was queued. */
    NOT_ON_LINE,

    /** The session is not ended, or gone. */
    NOT_ENDED,
}

class SessionRepository(private val dao: SessionDao, private val now: () -> Long = System::currentTimeMillis) {
    fun observeAll(): Flow<List<SessionEntity>> = dao.observeAll()
    fun observe(id: String) = dao.observe(id)
    fun observeSampleCount(id: String) = dao.observeSampleCount(id)
    fun observeLastSample(id: String) = dao.observeLastSample(id)
    fun observeLastNetTest(id: String) = dao.observeLastNetTest(id)

    suspend fun get(id: String) = dao.get(id)
    suspend fun recording(): SessionEntity? = dao.withState(SessionState.RECORDING).lastOrNull()

    private val legJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /** Starts recording before the rider says what they are on. */
    suspend fun startUnidentified(): SessionEntity {
        val s = SessionEntity(
            id = UUID.randomUUID().toString(),
            kind = null,
            state = SessionState.RECORDING,
            startedAt = now(),
            endedAt = null,
            title = "",
            tripJson = null,
            legJson = null,
            alightingStopId = null,
            carNumber = null,
            travelClass = null,
            stationJson = null,
            shape = null,
            shapePrecision = null,
            reportsJson = null,
            checklistJson = null,
            payload = null,
            keptSamples = null,
            keptNetTests = null,
            sentAt = null,
            lastError = null,
        )
        dao.insert(s)
        return s
    }

    /** Makes [id] a trip on [leg]; reports already filed are kept. */
    suspend fun setVehicle(id: String, leg: Leg) {
        val s = dao.get(id) ?: return
        if (!s.editable) return
        dao.update(
            s.copy(
                kind = "trip",
                title = listOfNotNull(leg.routeName, leg.headsign?.let { "to $it" }).joinToString(" "),
                legJson = legJson.encodeToString(Leg.serializer(), leg),
                alightingStopId = null,
                shape = leg.legGeometry?.points,
                shapePrecision = leg.legGeometry?.precision,
                reportsJson = s.reportsJson ?: sessionJson.encodeToString(Reports.serializer(), Reports.EMPTY),
                stationJson = null,
            ),
        )
    }

    suspend fun setAlighting(id: String, stopId: String?) {
        val s = dao.get(id) ?: return
        if (s.editable) dao.update(s.copy(alightingStopId = stopId))
    }

    /** Makes [id] a station session at [station]. */
    suspend fun setStation(id: String, station: Place) {
        val s = dao.get(id) ?: return
        if (!s.editable) return
        dao.update(
            s.copy(
                kind = "station",
                title = station.name,
                stationJson = sessionJson.encodeToString(Place.serializer(), station),
                checklistJson = s.checklistJson
                    ?: sessionJson.encodeToString(StationChecklist.serializer(), StationChecklist.EMPTY),
                legJson = null,
                alightingStopId = null,
                shape = null,
                shapePrecision = null,
            ),
        )
    }

    suspend fun setDetails(id: String, carNumber: String?, travelClass: String?) {
        val s = dao.get(id) ?: return
        if (s.editable) dao.update(s.copy(carNumber = carNumber, travelClass = travelClass))
    }

    fun leg(s: SessionEntity): Leg? = s.legJson?.let { legJson.decodeFromString(Leg.serializer(), it) }

    suspend fun samples(id: String) = dao.samples(id)

    /** The latest [limit] samples, oldest first. */
    suspend fun recentSamples(id: String, limit: Int) = dao.recentSamples(id, limit).asReversed()

    suspend fun addSample(sample: SampleEntity) = dao.insertSample(sample)
    suspend fun addNetTest(test: NetTestEntity) = dao.insertNetTest(test)

    suspend fun end(id: String) {
        val s = dao.get(id) ?: return
        if (s.state == SessionState.RECORDING) dao.update(s.copy(state = SessionState.ENDED, endedAt = now()))
    }

    suspend fun setReports(id: String, reports: Reports) {
        val s = dao.get(id) ?: return
        dao.update(s.copy(reportsJson = sessionJson.encodeToString(Reports.serializer(), reports)))
    }

    suspend fun setChecklist(id: String, checklist: StationChecklist) {
        val s = dao.get(id) ?: return
        dao.update(s.copy(checklistJson = sessionJson.encodeToString(StationChecklist.serializer(), checklist)))
    }

    /**
     * Brackets the recording with the leg's stops (trips), trims and builds
     * the upload, then drops the raw rows. Nothing is queued unless it
     * returns [SubmitResult.QUEUED].
     */
    suspend fun submit(id: String): SubmitResult {
        var s = dao.get(id) ?: return SubmitResult.NOT_ENDED
        if (s.state != SessionState.ENDED) return SubmitResult.NOT_ENDED
        val samples = dao.samples(id)
        when (s.kind) {
            "trip" -> {
                val leg = leg(s) ?: return SubmitResult.NOT_IDENTIFIED
                val b = bracketStops(leg, samples, s.alightingStopId) ?: return SubmitResult.NOT_ON_LINE
                val trip = buildTrip(leg, b.boarding, b.alighting, s.carNumber, s.travelClass)
                s = s.copy(
                    tripJson = sessionJson.encodeToString(Trip.serializer(), trip),
                    title = "${trip.routeName}: ${trip.boarding.name} to ${trip.alighting.name}",
                )
            }
            "station" -> if (s.stationJson == null) return SubmitResult.NOT_IDENTIFIED
            else -> return SubmitResult.NOT_IDENTIFIED
        }
        val built = buildSession(s, samples, dao.netTests(id), BuildConfig.VERSION_NAME)
        dao.queue(
            s.copy(
                state = SessionState.QUEUED,
                payload = sessionJson.encodeToString(zone.gtfs.wifi.session.SessionV1.serializer(), built),
                keptSamples = built.samples.size,
                keptNetTests = built.netTests.size,
            ),
        )
        return SubmitResult.QUEUED
    }

    suspend fun queued(): List<SessionEntity> = dao.withState(SessionState.QUEUED)

    suspend fun markSent(id: String) {
        val s = dao.get(id) ?: return
        dao.update(s.copy(state = SessionState.SENT, sentAt = now(), lastError = null))
    }

    suspend fun markRejected(id: String, error: String) {
        val s = dao.get(id) ?: return
        dao.update(s.copy(state = SessionState.REJECTED, lastError = error.take(500)))
    }

    suspend fun noteError(id: String, error: String) {
        val s = dao.get(id) ?: return
        dao.update(s.copy(lastError = error.take(500)))
    }

    suspend fun delete(id: String) = dao.delete(id)
}

private val SessionEntity.editable get() = state == SessionState.RECORDING || state == SessionState.ENDED
