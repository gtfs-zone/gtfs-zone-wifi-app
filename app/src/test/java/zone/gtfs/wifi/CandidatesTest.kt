package zone.gtfs.wifi

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.session.bearingAt
import zone.gtfs.wifi.session.decodePolyline
import zone.gtfs.wifi.session.nearestOnLine
import zone.gtfs.wifi.session.pointAlong
import zone.gtfs.wifi.transitous.TripSegment
import zone.gtfs.wifi.transitous.mergeRankings
import zone.gtfs.wifi.transitous.rankCandidates
import zone.gtfs.wifi.transitous.recentHeading
import zone.gtfs.wifi.transitous.traceProbes

class CandidatesTest {
    private val segments = Fixtures.segments
    private fun TripSegment.line() = decodePolyline(polyline, 6)
    private fun TripSegment.name() = trips.first().displayName

    /** The S7 from Hackescher Markt to Alexanderplatz, 13:53 to 13:54. */
    private val s7 = segments.single {
        it.name() == "S7" && it.from.name.startsWith("S Hackescher") && it.to.name.startsWith("S+U Alexanderplatz")
    }

    /** Halfway along the S7 segment, halfway through its run. */
    private val now = Instant.parse("2026-11-09T13:53:30Z")
    private val fix = pointAlong(s7.line(), 0.5)
    private val heading = bearingAt(s7.line(), nearestOnLine(s7.line(), fix).first)

    @Test
    fun theRightTripRanksFirst() {
        val ranked = rankCandidates(segments, fix, heading, now)
        assertEquals(s7.trips.first().tripId, ranked.first().tripId)
        assertTrue(ranked.size <= 8)
        assertEquals(ranked.size, ranked.map { it.tripId }.distinct().size)
        assertEquals(ranked.sortedBy { it.score }, ranked)
    }

    @Test
    fun farTripsAreDropped() {
        val far = segments.filter { nearestOnLine(it.line(), fix).second > Config.CANDIDATE_RADIUS_M }
            .flatMap { s -> s.trips.map { it.tripId } }
            .toSet()
        val near = segments.filter { nearestOnLine(it.line(), fix).second <= Config.CANDIDATE_RADIUS_M }
            .flatMap { s -> s.trips.map { it.tripId } }
            .toSet()
        assertTrue(far.isNotEmpty())
        val ranked = rankCandidates(segments, fix, null, now, limit = 100)
        assertTrue(ranked.all { it.distanceM <= Config.CANDIDATE_RADIUS_M })
        assertTrue(ranked.none { it.tripId in far - near })
    }

    @Test
    fun oppositeDirectionTripsAreDropped() {
        val s3Back = segments.single {
            it.name() == "S3" && it.from.name.startsWith("S+U Alexanderplatz") && it.to.name.startsWith("S Hackescher")
        }
        val id = s3Back.trips.first().tripId
        assertTrue(rankCandidates(segments, fix, null, now, limit = 100).any { it.tripId == id })
        assertFalse(rankCandidates(segments, fix, heading, now, limit = 100).any { it.tripId == id })
    }

    @Test
    fun headingNeedsTwoRecentSamplesApart() {
        val line = s7.line()
        val t = now.toEpochMilli()
        val a = Fixtures.sample(t - 20_000, pointAlong(line, 0.2))
        val b = Fixtures.sample(t, pointAlong(line, 0.8))
        assertNotNull(recentHeading(listOf(a, b)))
        assertNull(recentHeading(listOf(b, b.copy(t = t - 10_000))))
        assertNull(recentHeading(listOf(a.copy(t = t - 600_000), b)))
    }

    @Test
    fun traceProbesMergeIntoOneRanking() {
        val line = s7.line()
        val t = now.toEpochMilli()
        val samples = (0..6).map { Fixtures.sample(t - 30_000 + it * 10_000L, pointAlong(line, it / 6.0)) }
        val probes = traceProbes(samples)
        assertEquals(3, probes.size)
        val merged = mergeRankings(probes.map { rankCandidates(segments, it.at, it.heading, it.time) })
        assertEquals(s7.trips.first().tripId, merged.first().tripId)
        assertEquals(merged.size, merged.map { it.tripId }.distinct().size)
    }

    @Test
    fun aFixWithNoTripsNearbyHasNoCandidates() {
        assertTrue(rankCandidates(segments, LatLon(48.0, 11.0), null, now).isEmpty())
    }
}
