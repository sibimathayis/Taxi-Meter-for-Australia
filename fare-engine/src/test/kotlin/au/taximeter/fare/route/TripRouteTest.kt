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

class WaitingPeriodsTest {
    private val start = Instant.parse("2026-11-30T23:00:00Z") // 10 am Tuesday in Sydney, day rate
    private val metresPerDegreeLat = 6_371_008.8 * Math.PI / 180
    private fun fix(northMetres: Double, millis: Long) =
        LocationFix(-33.8688 + northMetres / metresPerDegreeLat, 151.2093, 5.0, millis)

    @Test
    fun legsAreMarkedAsTheMeterChargedThem() {
        val m = TripMeter(TariffLoader.forState("NSW"), "urban")
        m.start(start, 0)
        var north = 0.0
        var t = 2_000L
        m.onLocation(fix(north, t)) // 2 s waiting before the first fix
        repeat(10) { t += 1_000; north += 15.0; m.onLocation(fix(north, t)) } // 54 km/h
        val stoppedAt = north
        repeat(60) { t += 1_000; m.onLocation(fix(north, t)) } // stopped at lights for a minute
        repeat(5) { t += 1_000; north += 15.0; m.onLocation(fix(north, t)) }
        val trip = m.stop(start.plusMillis(t + 5_000), t + 5_000) // 5 s more waiting at the end
        val track = trip.track

        assertEquals(Leg.START, track.first().leg)
        assertEquals(2_000L, track.first().w)
        assertEquals(10, track.count { it.leg == Leg.DISTANCE && it.t <= 12_000 })
        assertEquals(60, track.count { it.leg == Leg.WAITING })
        assertEquals(5_000L, track.last().after)
        assertEquals(113.0, trip.waitingCentsPerMinute, 0.001) // $1.13 a minute

        val route = TripRoute(1, start.toString(), track, trip.waitingCentsPerMinute)
        // Everything charged as waiting shows on the map.
        assertEquals(trip.waitingSeconds * 1000, route.waitingMillis.toDouble(), 1.0)

        val periods = route.waitingPeriods()
        assertEquals(1, periods.size) // the 2 s and 5 s are too short for a pin
        val lights = periods.single()
        assertEquals(60_000L, lights.millis)
        assertEquals(12_000L, lights.startMillis)
        assertEquals(stoppedAt, (lights.at.lat + 33.8688) * metresPerDegreeLat, 0.01)
        assertEquals(au.taximeter.fare.Money(113), lights.charge)
        assertEquals(3, route.waitingPeriods(minSeconds = 0).size)
    }

    @Test
    fun separateStopsAreSeparatePins() {
        val p = listOf(
            TrackPoint(0.0, 0.0, 0, Leg.START),
            TrackPoint(0.0, 0.0, 30_000, Leg.WAITING, 30_000),
            TrackPoint(0.001, 0.0, 35_000, Leg.DISTANCE),
            TrackPoint(0.001, 0.0, 55_000, Leg.WAITING, 20_000),
            TrackPoint(0.001, 0.0, 75_000, Leg.WAITING, 20_000),
        )
        val periods = TripRoute(1, start.toString(), p).waitingPeriods()
        assertEquals(listOf(30_000L, 40_000L), periods.map { it.millis })
        assertEquals(listOf(0L, 35_000L), periods.map { it.startMillis })
        assertNull(periods.first().charge) // rate not known
    }

    @Test
    fun stretchesJoinUpAndFollowTheLegs() {
        val p = listOf(
            TrackPoint(0.0, 0.0, 0, Leg.START),
            TrackPoint(0.0, 0.0, 1, Leg.DISTANCE),
            TrackPoint(0.0, 0.0, 2, Leg.DISTANCE),
            TrackPoint(0.0, 0.0, 3, Leg.WAITING),
            TrackPoint(0.0, 0.0, 4, Leg.DISTANCE),
        )
        val s = TripRoute(1, start.toString(), p).stretches()
        assertEquals(listOf(Leg.DISTANCE, Leg.WAITING, Leg.DISTANCE), s.map { it.leg })
        assertEquals(listOf(listOf(0L, 1L, 2L), listOf(2L, 3L), listOf(3L, 4L)), s.map { st -> st.points.map { it.t } })
        assertTrue(TripRoute(1, start.toString(), p.take(1)).stretches().isEmpty())
    }

    @Test
    fun aTunnelOnlyShowsTheTimeLeftOverAsWaiting() {
        val m = TripMeter(TariffLoader.forState("NSW"), "urban")
        m.start(start, 0)
        m.onLocation(fix(0.0, 0))
        // 1 km in 60 s with no fixes: at 26 km/h that takes about 138 s, so nothing is left over.
        m.onLocation(fix(1_000.0, 60_000))
        // 100 m in 60 s: 13.8 s of driving, the rest waiting.
        m.onLocation(fix(1_100.0, 120_000))
        val track = m.stop(start.plusSeconds(120), 120_000).track
        assertEquals(listOf(Leg.START, Leg.GAP, Leg.GAP), track.map { it.leg })
        assertEquals(0L, track[1].w)
        assertEquals(46_154.0, track[2].w.toDouble(), 2.0)
    }
}
