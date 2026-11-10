package zone.gtfs.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.gtfs.wifi.session.LatLon
import zone.gtfs.wifi.transitous.buildTrip
import zone.gtfs.wifi.transitous.dedupeStops
import zone.gtfs.wifi.transitous.gtfsIds
import zone.gtfs.wifi.transitous.gtfsStopId
import zone.gtfs.wifi.transitous.stopsAhead

class TransitousTest {
    @Test
    fun derivesGtfsIds() {
        val ids = gtfsIds("20261108_14:19_de-DELFI_3468911239", "de-DELFI_de:VBB:11000000|R-Bahn|FEX:_100", "10434")
        assertEquals("de-DELFI", ids.feed)
        assertEquals("3468911239", ids.tripId)
        assertEquals("de:VBB:11000000|R-Bahn|FEX:_100", ids.routeId)
        assertEquals("10434", ids.agencyId)
        assertEquals("20261108", ids.serviceDate)
        assertEquals("de:11000:900003200:1:50", gtfsStopId("de-DELFI_de:11000:900003200:1:50"))
    }

    @Test
    fun unparseableIdsAreNull() {
        val ids = gtfsIds("weird", "noseparator", "")
        assertNull(ids.tripId)
        assertNull(ids.routeId)
        assertNull(ids.agencyId)
        assertNull(gtfsStopId("_x"))
    }

    @Test
    fun buildsATrip() {
        val leg = Fixtures.leg
        val trip = buildTrip(leg, leg.stops[3], leg.stops[6], " 7 ", "")
        assertEquals("S7", trip.routeName)
        assertEquals("de-VBB", trip.gtfs.feed)
        assertEquals("310740425", trip.gtfs.tripId)
        assertEquals("de-VBB_10162_109", trip.transitousRouteId)
        assertEquals("S Potsdam Hauptbahnhof", trip.headsign)
        assertEquals(leg.stops[3].stopId, trip.boarding.transitousStopId)
        assertEquals(leg.stops[6].stopId, trip.alighting.transitousStopId)
        assertEquals("7", trip.carNumber)
        assertNull(trip.travelClass)
        assertTrue(trip.boarding.scheduledTime < trip.alighting.scheduledTime)
    }

    @Test
    fun stopsAheadStartAfterTheRider() {
        val leg = Fixtures.leg
        val at = LatLon(leg.stops[4].lat, leg.stops[4].lon)
        val ahead = stopsAhead(leg, at)
        assertEquals(leg.stops[5].stopId, ahead.first().stopId)
        assertEquals(leg.to.stopId, ahead.last().stopId)
        assertEquals(leg.stops.size - 1, stopsAhead(leg, null).size)
    }

    @Test
    fun nearbyStopsAreOnePerName() {
        val at = LatLon(52.5255, 13.3694)
        val stops = dedupeStops(Fixtures.stops, at, 600.0)
        assertEquals(stops.map { it.name.lowercase() }.distinct().size, stops.size)
        assertTrue(stops.size < Fixtures.stops.size)
    }
}
