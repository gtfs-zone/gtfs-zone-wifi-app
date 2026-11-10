package zone.gtfs.wifi.transitous

import zone.gtfs.wifi.session.Place
import zone.gtfs.wifi.session.Trip
import zone.gtfs.wifi.session.TripStop
import zone.gtfs.wifi.session.timestamp

private fun StopPlace.toTripStop(time: String?): TripStop {
    val id = stopId ?: error("Transitous stop $name has no stopId")
    return TripStop(
        transitousStopId = id,
        transitousParentId = parentId,
        gtfsStopId = gtfsStopId(id),
        name = name.take(256),
        lat = lat,
        lon = lon,
        scheduledTime = timestamp(time ?: error("Transitous stop $name has no scheduled time")),
    )
}

fun MapStop.toPlace() = Place(
    transitousStopId = stopId,
    transitousParentId = parentId,
    gtfsStopId = gtfsStopId(stopId),
    name = name.take(256),
    lat = lat,
    lon = lon,
)

private fun String?.clean(max: Int) = this?.trim()?.takeIf { it.isNotEmpty() }?.take(max)

fun buildTrip(
    leg: Leg,
    boarding: StopPlace,
    alighting: StopPlace,
    carNumber: String?,
    travelClass: String?,
): Trip {
    val tripId = leg.tripId ?: error("Transitous leg has no tripId")
    val routeId = leg.routeId ?: error("Transitous leg $tripId has no routeId")
    return Trip(
        transitousTripId = tripId,
        transitousRouteId = routeId,
        transitousSource = leg.source.clean(512),
        gtfs = gtfsIds(tripId, routeId, leg.agencyId),
        routeName = leg.routeName.take(256),
        routeType = leg.routeType?.takeIf { it >= 0 },
        mode = leg.mode.clean(64),
        agencyName = leg.agencyName.clean(256),
        headsign = leg.headsign.clean(256),
        tripShortName = leg.tripShortName.clean(64),
        boarding = boarding.toTripStop(
            boarding.scheduledDeparture ?: boarding.departure ?: boarding.scheduledArrival ?: boarding.arrival,
        ),
        alighting = alighting.toTripStop(
            alighting.scheduledArrival ?: alighting.arrival ?: alighting.scheduledDeparture ?: alighting.departure,
        ),
        carNumber = carNumber.clean(32),
        travelClass = travelClass.clean(32),
    )
}
