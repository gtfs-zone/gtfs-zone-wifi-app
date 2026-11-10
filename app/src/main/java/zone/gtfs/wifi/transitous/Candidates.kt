package zone.gtfs.wifi.transitous

import java.time.Instant
import zone.gtfs.wifi.Config
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.session.Located
import zone.gtfs.wifi.session.angleBetween
import zone.gtfs.wifi.session.bearingAt
import zone.gtfs.wifi.session.bearingDeg
import zone.gtfs.wifi.session.decodePolyline
import zone.gtfs.wifi.session.haversineM
import zone.gtfs.wifi.session.nearestOnLine
import zone.gtfs.wifi.session.pointAlong

/** A trip the rider may be on, from its best matching segment. */
data class Candidate(
    val tripId: String,
    val displayName: String?,
    val segment: TripSegment,
    /** Metres from the rider to the segment's line. */
    val distanceM: Double,
    /** Metres from the rider to where the vehicle should be now. */
    val expectedM: Double,
    val score: Double,
)

/** A point of the recorded trace to look up candidates for. */
data class Probe(val at: LatLon, val time: Instant, val heading: Double?)

private const val HEADING_MIN_M = 50.0
private const val HEADING_MAX_AGE_MS = 120_000L
private const val HEADING_MAX_OFF_DEG = 100.0
private const val EXPECTED_WEIGHT = 0.5
private const val TOP = 8

private val Located.pos get() = LatLon(lat, lon)

/**
 * Ranks the trips of [segments] for a rider at [fix] at time [now]: score is
 * the distance to the segment's line plus half the distance to where the
 * vehicle should be by its departure and arrival times. Segments more than
 * [Config.CANDIDATE_RADIUS_M] away, or more than 100 degrees off [heading],
 * are dropped. One entry per trip (its best segment), best first.
 */
fun rankCandidates(
    segments: List<TripSegment>,
    fix: LatLon,
    heading: Double?,
    now: Instant,
    limit: Int = TOP,
): List<Candidate> {
    val best = mutableMapOf<String, Candidate>()
    for (seg in segments) {
        val line = runCatching { decodePolyline(seg.polyline, 6) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: continue
        val (pos, d) = nearestOnLine(line, fix)
        if (d > Config.CANDIDATE_RADIUS_M) continue
        if (heading != null) {
            val along = bearingAt(line, pos)
            if (along != null && angleBetween(along, heading) > HEADING_MAX_OFF_DEG) continue
        }
        val expected = haversineM(fix, pointAlong(line, progress(seg, now)))
        val score = d + EXPECTED_WEIGHT * expected
        for (trip in seg.trips) {
            val prev = best[trip.tripId]
            if (prev == null || score < prev.score) {
                best[trip.tripId] = Candidate(trip.tripId, trip.displayName, seg, d, expected, score)
            }
        }
    }
    return best.values.sortedBy { it.score }.take(limit)
}

/** Share of the segment travelled at [now], by its departure and arrival, 0 to 1. */
private fun progress(seg: TripSegment, now: Instant): Double {
    val dep = runCatching { Instant.parse(seg.departure).toEpochMilli() }.getOrNull() ?: return 0.0
    val arr = runCatching { Instant.parse(seg.arrival).toEpochMilli() }.getOrNull() ?: return 0.0
    if (arr <= dep) return 0.0
    return ((now.toEpochMilli() - dep).toDouble() / (arr - dep)).coerceIn(0.0, 1.0)
}

/**
 * Direction of travel at the latest of [samples]: the bearing from the most
 * recent earlier sample more than 50 m away, within the last 2 minutes.
 * Null when there is none.
 */
fun recentHeading(samples: List<Located>): Double? {
    val sorted = samples.sortedBy { it.t }
    val last = sorted.lastOrNull() ?: return null
    for (s in sorted.asReversed()) {
        if (last.t - s.t > HEADING_MAX_AGE_MS) break
        if (haversineM(s.pos, last.pos) > HEADING_MIN_M) return bearingDeg(s.pos, last.pos)
    }
    return null
}

/** Up to [count] points spread over a recorded trace, each with its heading. */
fun traceProbes(samples: List<Located>, count: Int = 3): List<Probe> {
    val sorted = samples.sortedBy { it.t }
    if (sorted.isEmpty()) return emptyList()
    return (0 until count)
        .map { ((it + 0.5) / count * sorted.size).toInt().coerceAtMost(sorted.lastIndex) }
        .distinct()
        .map { i ->
            val s = sorted[i]
            Probe(s.pos, Instant.ofEpochMilli(s.t), recentHeading(sorted.subList(0, i + 1)))
        }
}

/**
 * Merges candidate lists from several probes of one trace: trips seen by
 * more probes first, then by mean score.
 */
fun mergeRankings(rankings: List<List<Candidate>>, limit: Int = TOP): List<Candidate> =
    rankings.flatten()
        .groupBy { it.tripId }
        .values
        .sortedWith(compareBy({ -it.size }, { group -> group.sumOf { it.score } / group.size }))
        .map { group -> group.minBy { it.score } }
        .take(limit)
