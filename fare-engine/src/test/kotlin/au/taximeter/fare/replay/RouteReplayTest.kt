package au.taximeter.fare.replay

import au.taximeter.fare.FareMeter
import au.taximeter.fare.Money
import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.TripMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// NSW urban day rates: $5.17 flagfall, $2.61/km for the first 12 km, $1.13/min waiting, 26 km/h
// threshold. 2026-12-01T10:00 Sydney (a Tuesday) is 2026-11-30T23:00Z.
class RouteReplayTest {
    private val nsw = TariffLoader.forState("NSW")
    private val dayStart = Instant.parse("2026-11-30T23:00:00Z")
    private val sample = KmlParser.parse(javaClass.getResourceAsStream("/routes/sample-tunnel.kml")!!.readBytes())

    /** Replays [replay] into a fresh meter with a fix every second, like the app does. */
    private fun drive(replay: RouteReplay, extraSeconds: Int = 0, dropGps: (Long) -> Boolean = { false }): Pair<TripMeter, Long> {
        val meter = TripMeter(nsw, "urban")
        meter.start(dayStart, 0)
        val end = replay.durationMillis + extraSeconds * 1000L
        var t = 0L
        while (t <= end) {
            if (!dropGps(t)) replay.fixAt(t)?.let { meter.onLocation(LocationFix(it.latitude, it.longitude, it.accuracyMetres, t)) }
            t += 1000
        }
        return meter to end
    }

    @Test
    fun steadySpeedTimingWhenTheFileHasNoTimes() {
        val replay = RouteReplay(sample, speedKmh = 50.0)
        assertEquals(6000.0, replay.lengthMetres, 1.0)
        assertEquals(432_000.0, replay.durationMillis.toDouble(), 100.0) // 6 km at 50 km/h
    }

    @Test
    fun noFixesInTheTunnel() {
        val replay = RouteReplay(sample, speedKmh = 36.0) // 10 m/s, so 2 km in at 200 s
        assertNotNull(replay.fixAt(195_000))
        assertNull(replay.fixAt(205_000))
        assertTrue(replay.inTunnel(250_000))
        assertNull(replay.fixAt(295_000))
        // Just out of the tunnel the fix is scattered and poor, then settles.
        assertEquals(RouteReplay.NOISY_ACCURACY, replay.fixAt(301_000)!!.accuracyMetres, 0.0)
        assertEquals(RouteReplay.GOOD_ACCURACY, replay.fixAt(305_000)!!.accuracyMetres, 0.0)
        assertFalse(replay.inTunnel(305_000))
    }

    @Test
    fun parksAtTheEndOfTheRoute() {
        val replay = RouteReplay(sample)
        val end = replay.fixAt(replay.durationMillis + 60_000)!!
        assertEquals(sample.points.last().latitude, end.latitude, 1e-9)
    }

    @Test
    fun wholeRouteIsChargedByDistanceIncludingTheTunnel() {
        val (meter, end) = drive(RouteReplay(sample, speedKmh = 50.0), extraSeconds = 2)
        val trip = meter.stop(dayStart, end)
        assertEquals(6.0, trip.distanceKm, 0.01)
        assertEquals(1, trip.gpsGaps)
        assertEquals(1.0, trip.gapDistanceKm, 0.1) // the tunnel plus a few seconds either side
        assertEquals(0.0, trip.waitingSeconds, 2.0) // parked at Work for the last seconds
        // 6 km at $2.61 = $15.66, plus $5.17 flagfall.
        assertEquals(Money(2083).cents.toDouble(), trip.fare.total.cents.toDouble(), 2.0)
    }

    @Test
    fun meterShowsGpsLostInTheTunnel() {
        val replay = RouteReplay(sample, speedKmh = 36.0)
        val meter = TripMeter(nsw, "urban")
        meter.start(dayStart, 0)
        for (t in 0L..250_000L step 1000) replay.fixAt(t)?.let { meter.onLocation(LocationFix(it.latitude, it.longitude, it.accuracyMetres, t)) }
        assertTrue(meter.reading(250_000).gpsLost)
        assertFalse(meter.reading(201_000).gpsLost)
    }

    @Test
    fun dropGpsByHandIsFilledInTheSameWay() {
        // Drop GPS for a minute in the open, from 1 km to about 1.8 km.
        val (meter, end) = drive(RouteReplay(sample, speedKmh = 50.0), extraSeconds = 2) { t -> t in 72_000L until 132_000L }
        val trip = meter.stop(dayStart, end)
        assertEquals(6.0, trip.distanceKm, 0.01)
        assertEquals(2, trip.gpsGaps)
        assertEquals(0.0, trip.waitingSeconds, 2.0) // parked at Work for the last seconds
    }

    @Test
    fun slowTunnelChargesDistanceAndOnlyTheLeftoverTimeAsWaiting() {
        val m = FareMeter(nsw, "urban", dayStart)
        // 1 km in 5 minutes. At 26 km/h, 1 km takes 138.5 s, so 161.5 s is waiting.
        m.recordGap(1000.0, 300.0)
        assertEquals(1.0, m.chargedDistanceKm, 1e-9)
        assertEquals(161.5, m.waitingTimeSeconds, 0.1)
        assertEquals(Money(261), m.fare().distanceCharge)
        assertEquals(Money(304), m.fare().waitingCharge)
    }

    @Test
    fun fastGapHasNoWaitingTime() {
        val m = FareMeter(nsw, "urban", dayStart)
        m.recordGap(1000.0, 60.0)
        assertEquals(0.0, m.waitingTimeSeconds, 0.0)
        assertEquals(Money(261), m.fare().distanceCharge)
    }

    @Test
    fun fileTimesSetThePace() {
        val start = Instant.parse("2026-12-03T08:00:00Z")
        val route = KmlRoute(
            "Timed",
            listOf(
                ReplayPoint(-33.950, 151.2, time = start),
                ReplayPoint(-33.949, 151.2), // no time: placed by distance
                ReplayPoint(-33.948, 151.2, time = start.plusSeconds(100)),
            ),
        )
        val replay = RouteReplay(route)
        assertEquals(100_000L, replay.durationMillis)
        assertEquals(-33.949, replay.fixAt(50_000)!!.latitude, 1e-5)
    }
}
