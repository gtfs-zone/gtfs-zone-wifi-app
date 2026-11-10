package zone.gtfs.wifi.transitous

import zone.gtfs.wifi.Config
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.session.LinePos
import zone.gtfs.wifi.session.Located
import zone.gtfs.wifi.session.decodePolyline
import zone.gtfs.wifi.session.distanceAlong
import zone.gtfs.wifi.session.nearestOnLine

/** The trip stops around the recorded part of a ride. */
data class Bracket(val boarding: StopPlace, val alighting: StopPlace)

val StopPlace.latLon get() = LatLon(lat, lon)

/** The leg's line: its geometry, else the straight line through its stops. */
fun legLine(leg: Leg): List<LatLon> =
    leg.legGeometry?.let { runCatching { decodePolyline(it.points, it.precision) }.getOrNull() }
        ?.takeIf { it.size >= 2 }
        ?: leg.stops.map { it.latLon }

/**
 * Picks the boarding and alighting stops for [samples] on [leg]. Stops and
 * the samples within [radius] of the line are projected onto it.
 *
 * - boarding: the last stop at or before the earliest on-line position, when
 *   it is within [radius] behind; else a stop within [radius] ahead of it;
 *   else the last stop before it
 * - alighting: [alightingStopId] when it comes after boarding, else the
 *   first stop at or after the furthest on-line position
 *
 * Null when no sample is on the line.
 */
fun <T : Located> bracketStops(
    leg: Leg,
    samples: List<T>,
    alightingStopId: String? = null,
    radius: Double = Config.TRIM_RADIUS_M,
): Bracket? {
    val stops = leg.stops
    val line = legLine(leg)
    val onLine = samples
        .map { nearestOnLine(line, LatLon(it.lat, it.lon)) }
        .filter { it.second <= radius }
        .map { it.first }
    if (onLine.isEmpty()) return null
    val first = onLine.min()
    val last = onLine.max()
    val stopPos: List<LinePos> = stops.map { nearestOnLine(line, it.latLon).first }
    val stopM = stopPos.map { distanceAlong(line, it) }
    val firstM = distanceAlong(line, first)

    val before = stopPos.indexOfLast { it <= first }
    val ahead = stopPos.indexOfFirst { it > first }.takeIf { it >= 0 && stopM[it] - firstM <= radius }
    val boarding = when {
        before >= 0 && firstM - stopM[before] <= radius -> before
        ahead != null -> ahead
        before >= 0 -> before
        else -> 0
    }.coerceAtMost(stops.lastIndex - 1)

    val picked = alightingStopId?.let { id -> stops.indexOfFirst { it.stopId == id } }?.takeIf { it > boarding }
    val after = stopPos.indexOfFirst { it >= last }
    val alighting = picked ?: if (after < 0) stops.lastIndex else maxOf(after, boarding + 1)
    return Bracket(stops[boarding], stops[alighting])
}

/** Stops the rider can still get off at, from where they are on [leg]. */
fun stopsAhead(leg: Leg, at: LatLon?): List<StopPlace> {
    val stops = leg.stops.drop(1)
    if (at == null) return stops.filter { it.dropoffType != "NOT_ALLOWED" }
    val line = legLine(leg)
    val here = nearestOnLine(line, at).first
    return stops.filter { it.dropoffType != "NOT_ALLOWED" && nearestOnLine(line, it.latLon).first > here }
}
