package zone.gtfs.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import zone.gtfs.wifi.data.SampleEntity
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.session.LinePos
import zone.gtfs.wifi.session.distanceAlong
import zone.gtfs.wifi.session.nearestOnLine
import zone.gtfs.wifi.session.pointAlong
import zone.gtfs.wifi.transitous.bracketStops
import zone.gtfs.wifi.transitous.latLon
import zone.gtfs.wifi.transitous.legLine

class BracketTest {
    private val leg = Fixtures.leg
    private val stops = leg.stops
    private val line = legLine(leg)
    private val length = distanceAlong(line, LinePos(line.size - 1, 0.0))
    private val stopM = stops.map { distanceAlong(line, nearestOnLine(line, it.latLon).first) }
    private val t0 = 1_762_600_000_000L

    /** A stop index whose next stop is more than 1 km on. */
    private val k = (3 until stops.size - 6).first { stopM[it + 1] - stopM[it] > 1_000 }

    private fun at(m: Double): LatLon = pointAlong(line, m / length)

    /** Samples every 200 m from [fromM] to [toM] along the line. */
    private fun ride(fromM: Double, toM: Double) =
        generateSequence(fromM) { it + 200.0 }.takeWhile { it <= toM }.toList().plus(toM)
            .mapIndexed { i, m -> Fixtures.sample(t0 + i * 10_000L, at(m)) }

    private fun mid(i: Int) = (stopM[i] + stopM[i + 1]) / 2

    @Test
    fun startMidSegmentBoardsAtThePreviousStop() {
        val b = bracketStops(leg, ride(mid(k), stopM[k + 4]))!!
        assertEquals(stops[k].stopId, b.boarding.stopId)
    }

    @Test
    fun startAtAStopBoardsThere() {
        val b = bracketStops(leg, ride(stopM[k + 1], stopM[k + 4]))!!
        assertEquals(stops[k + 1].stopId, b.boarding.stopId)
    }

    @Test
    fun startJustBeforeAStopBoardsThere() {
        val b = bracketStops(leg, ride(stopM[k + 1] - 40, stopM[k + 4]))!!
        assertEquals(stops[k + 1].stopId, b.boarding.stopId)
    }

    @Test
    fun withoutAPickAlightsAtTheNextStopAfterTheLastSample() {
        val b = bracketStops(leg, ride(mid(k), mid(k + 3)))!!
        assertEquals(stops[k].stopId, b.boarding.stopId)
        assertEquals(stops[k + 4].stopId, b.alighting.stopId)
    }

    @Test
    fun aPickAfterBoardingWins() {
        val samples = ride(mid(k), mid(k + 1))
        assertEquals(stops[k + 5].stopId, bracketStops(leg, samples, stops[k + 5].stopId)!!.alighting.stopId)
        assertEquals(stops[k + 2].stopId, bracketStops(leg, samples, stops[0].stopId)!!.alighting.stopId)
    }

    @Test
    fun noSampleOnTheLineGivesNull() {
        val off = (0 until 5).map { Fixtures.sample(t0 + it * 10_000L, LatLon(48.137, 11.575)) }
        assertNull(bracketStops(leg, off))
        assertNull(bracketStops(leg, emptyList<SampleEntity>()))
    }
}
