package au.taximeter.fare.route

import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.TripMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TripRouteTest {
    private val start = Instant.parse("2026-11-30T23:00:00Z")

    private fun route(n: Int) = TripRoute(
        tripId = start.toEpochMilli(),
        startedAt = start.toString(),
        points = (0 until n).map { TrackPoint(-33.8688 + it * 0.001, 151.2093, it * 1000L) },
    )

    @Test
    fun meterKeepsTheTrackWithTimesFromStart() {
        val m = TripMeter(TariffLoader.forState("NSW"), "urban")
        m.start(start, 5_000)
        m.onLocation(LocationFix(-33.8688, 151.2093, 5.0, 6_000))
        m.onLocation(LocationFix(-33.8698, 151.2093, 50.0, 7_000)) // too inaccurate, not kept
        m.onLocation(LocationFix(-33.8698, 151.2093, 5.0, 46_000))
        val trip = m.stop(start.plusSeconds(60), 65_000)
        assertEquals(listOf(1_000L, 41_000L), trip.track.map { it.t })
        assertEquals(trip.route, trip.track.map { it.point })
    }

    @Test
    fun googleMapsLinkGoesFromPickUpToDropOffThroughWaypoints() {
        val url = route(100).googleMapsUrl(maxWaypoints = 3)!!
        assertTrue(url.startsWith("https://www.google.com/maps/dir/?api=1&origin=-33.868800,151.209300&destination=-33.769800,151.209300&travelmode=driving&waypoints="))
        assertEquals(3, url.substringAfter("waypoints=").split("%7C").size)
        assertNull(route(1).googleMapsUrl())
        assertEquals("https://www.google.com/maps/dir/?api=1&origin=-33.868800,151.209300&destination=-33.867800,151.209300&travelmode=driving", route(2).googleMapsUrl())
    }

    @Test
    fun waypointsAreSpreadAlongTheRoute() {
        val via = route(101).waypoints(4)
        assertEquals(listOf(20L, 40L, 60L, 80L), via.map { it.t / 1000 })
    }

    @Test
    fun gpxHasEveryPointWithItsTime() {
        val gpx = route(3).toGpx("Trip <1>")
        assertTrue(gpx.contains("<name>Trip &lt;1&gt;</name>"))
        assertEquals(3, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.contains("""<trkpt lat="-33.866800" lon="151.209300"><time>2026-11-30T23:00:02Z</time></trkpt>"""))
    }

    @Test
    fun roundTripsThroughJson() {
        val r = route(5)
        assertEquals(r, TripRoute.fromJson(r.toJson()))
        assertNull(TripRoute.fromJson("not json"))
    }
}
