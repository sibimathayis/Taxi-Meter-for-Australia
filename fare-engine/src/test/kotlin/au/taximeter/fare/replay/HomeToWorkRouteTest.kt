package au.taximeter.fare.replay

import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.TripMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The owner's real Home to Work route (Marsfield to Alexandria, a Google My Maps export with one
 * LineString and Home/Work pins), replayed through the meter at the default 50 km/h.
 */
class HomeToWorkRouteTest {
    private val nsw = TariffLoader.forState("NSW")
    private val dayStart = Instant.parse("2026-11-30T23:00:00Z") // Tuesday 10:00 Sydney
    private val route = KmlParser.parse(javaClass.getResourceAsStream("/routes/home-to-work.kml")!!.readBytes())

    private fun drive(route: KmlRoute): au.taximeter.fare.trip.CompletedTrip {
        val replay = RouteReplay(route)
        val meter = TripMeter(nsw, "urban")
        meter.start(dayStart, 0)
        var t = 0L
        while (t <= replay.durationMillis + 1000) {
            replay.fixAt(t)?.let { meter.onLocation(LocationFix(it.latitude, it.longitude, it.accuracyMetres, t)) }
            t += 1000
        }
        return meter.stop(dayStart, t)
    }

    @Test
    fun readsTheRoute() {
        assertEquals("Home to Work", route.name)
        assertEquals(0, route.tunnelCount) // the file doesn't mark any tunnels
        assertTrue(route.points.size > 600)
        // Starts at Home (Marsfield) and ends at Work (Alexandria).
        assertEquals(-33.782, route.points.first().latitude, 1e-4)
        assertEquals(-33.9075, route.points.last().latitude, 1e-3)
        val km = RouteReplay(route).lengthMetres / 1000
        assertEquals(23.19, km, 0.05)
    }

    @Test
    fun meterChargesTheWholeRouteByDistance() {
        val km = RouteReplay(route).lengthMetres / 1000
        val trip = drive(route)
        assertEquals(km, trip.distanceKm, 0.05)
        assertEquals(0, trip.gpsGaps)
        println("Home to Work, no tunnel: %.2f km, fare %s".format(trip.distanceKm, trip.fare.total))
    }

    @Test
    fun sydneyHarbourTunnelIsFilledIn() {
        // Mark the Harbour Tunnel stretch (roughly Milsons Point to the CBD) as a tunnel, as a
        // polygon or a "tunnel" piece in the file would.
        val withTunnel = route.copy(
            points = route.points.map { p ->
                if (p.longitude in 151.212..151.215 && p.latitude in -33.862..-33.850) p.copy(tunnel = true) else p
            },
        )
        assertEquals(1, withTunnel.tunnelCount)
        val plain = drive(route)
        val trip = drive(withTunnel)
        assertEquals(1, trip.gpsGaps)
        // The tunnel is nearly straight, so the straight line loses only a few metres.
        assertEquals(plain.distanceKm, trip.distanceKm, 0.05)
        assertEquals(plain.fare.total.cents.toDouble(), trip.fare.total.cents.toDouble(), 15.0)
        println("Home to Work, Harbour Tunnel gap %.2f km: %.2f km, fare %s (no tunnel %s)"
            .format(trip.gapDistanceKm, trip.distanceKm, trip.fare.total, plain.fare.total))
    }
}
