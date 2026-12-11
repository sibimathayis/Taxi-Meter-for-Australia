package au.taximeter.fare.trip

import au.taximeter.fare.Money
import au.taximeter.fare.tariff.TariffLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// NSW urban day rates from tariffs/nsw.json: $5.17 flagfall, $2.61/km for the first 12 km,
// $1.13/min waiting. 2026-12-01T10:00 Sydney (a Tuesday) is 2026-11-30T23:00Z.
class TripMeterTest {
    private val nsw = TariffLoader.forState("NSW")
    private val dayStart = Instant.parse("2026-11-30T23:00:00Z")
    private val metresPerDegreeLat = 6_371_008.8 * Math.PI / 180

    private fun meter() = TripMeter(nsw, "urban")

    /** A fix [northMetres] north of a point in Sydney, taken at [millis]. */
    private fun fix(northMetres: Double, millis: Long, accuracy: Double = 5.0) =
        LocationFix(-33.8688 + northMetres / metresPerDegreeLat, 151.2093, accuracy, millis)

    @Test
    fun readyMeterShowsNoFare() {
        val reading = meter().reading(0)
        assertEquals(TripState.READY, reading.state)
        assertNull(reading.fare)
        assertEquals(0L, reading.elapsedMillis)
        assertNull(reading.total)
    }

    @Test
    fun meterTotalIncludesNswLevy() {
        val m = meter()
        m.start(dayStart, 0)
        val reading = m.reading(0)
        assertEquals(Money(517), reading.fare!!.total) // metered fare alone
        assertEquals(listOf(Money(132)), reading.levies.map { it.amount })
        assertEquals(Money(649), reading.total) // $5.17 flagfall + $1.32 levy
    }

    @Test
    fun summaryTotalMatchesMeterTotal() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        for (s in 1..60) m.onLocation(fix(s * 1000.0 / 60, s * 1000L))
        val shown = m.reading(60_000).total
        val trip = m.stop(dayStart.plusSeconds(60), 60_000)
        val summary = au.taximeter.fare.summary.TripSummary(trip)
        assertEquals(Money(778), summary.meteredFare)
        assertEquals(Money(132), summary.leviesTotal)
        assertEquals(shown, summary.total)
    }

    @Test
    fun startShowsFlagfall() {
        val m = meter()
        m.start(dayStart, 0)
        assertEquals(Money(517), m.reading(0).fare!!.total)
    }

    @Test
    fun drivingIsChargedByDistance() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        // 1 km in 60 s is 60 km/h: charged by distance.
        for (s in 1..60) assertTrue(m.onLocation(fix(s * 1000.0 / 60, s * 1000L)))
        val reading = m.reading(60_000)
        assertEquals(1.0, reading.distanceKm, 1e-6)
        assertEquals(Money(261), reading.fare!!.distanceCharge)
        assertEquals(Money.ZERO, reading.fare!!.waitingCharge)
        assertEquals(Money(778), reading.fare!!.total)
    }

    @Test
    fun standingStillIsChargedAsWaitingTime() {
        val m = meter()
        m.start(dayStart, 0)
        for (s in 0..120) m.onLocation(fix(0.0, s * 1000L))
        val fare = m.reading(120_000).fare!!
        assertEquals(Money(226), fare.waitingCharge) // 2 minutes at $1.13
        assertEquals(Money.ZERO, fare.distanceCharge)
    }

    @Test
    fun gpsDriftWhileStoppedAddsNoDistance() {
        val m = meter()
        m.start(dayStart, 0)
        for (s in 0..60) m.onLocation(fix(if (s % 2 == 0) 0.0 else 2.0, s * 1000L))
        assertEquals(0.0, m.reading(60_000).distanceKm, 0.0)
    }

    @Test
    fun timeBeforeFirstFixIsWaitingTime() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 60_000))
        assertEquals(Money(113), m.reading(60_000).fare!!.waitingCharge)
    }

    @Test
    fun inaccurateFixesAreSkippedAndTheNextGoodFixCoversTheGap() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        assertFalse(m.onLocation(fix(500.0, 30_000, accuracy = 80.0)))
        assertTrue(m.onLocation(fix(1000.0, 60_000)))
        assertEquals(1.0, m.reading(60_000).distanceKm, 1e-6)
        assertEquals(Money(261), m.reading(60_000).fare!!.distanceCharge)
    }

    @Test
    fun impossibleJumpIsIgnored() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        assertFalse(m.onLocation(fix(5_000.0, 1_000))) // 18,000 km/h
        assertEquals(0.0, m.reading(1_000).distanceKm, 0.0)
    }

    @Test
    fun pausedTimeAndMovementAreNotCharged() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        m.onLocation(fix(1000.0, 60_000))
        m.pause(60_000)
        assertFalse(m.onLocation(fix(3000.0, 120_000)))
        m.resume(300_000)
        m.onLocation(fix(5000.0, 300_000))
        m.onLocation(fix(6000.0, 360_000))
        val reading = m.reading(360_000)
        assertEquals(2.0, reading.distanceKm, 1e-6)
        // 2 km at $2.61 = $5.22; floating point GPS distances can land a hair under 2 km.
        assertEquals(522.0, reading.fare!!.distanceCharge.cents.toDouble(), 1.0)
        assertEquals(Money.ZERO, reading.fare!!.waitingCharge)
        assertEquals(120_000L, reading.elapsedMillis)
    }

    @Test
    fun elapsedTimeRunsWithoutFixes() {
        val m = meter()
        m.start(dayStart, 1_000)
        assertEquals(9_000L, m.reading(10_000).elapsedMillis)
    }

    @Test
    fun stopHandsOverTheCompletedTrip() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 0))
        m.onLocation(fix(1000.0, 60_000))
        val ended = dayStart.plusSeconds(120)
        // Stopped for the last minute with no new fix: charged as waiting.
        val trip = m.stop(ended, 120_000)
        assertEquals(TripState.STOPPED, m.state)
        assertEquals(dayStart, trip.startedAt)
        assertEquals(ended, trip.endedAt)
        assertEquals("Urban", trip.areaName)
        assertEquals(1.0, trip.distanceKm, 1e-6)
        assertEquals(60.0, trip.waitingSeconds, 1e-9)
        assertEquals(120_000L, trip.meteredMillis)
        assertEquals(Money(517 + 261 + 113), trip.fare.total)
        assertFalse(m.onLocation(fix(2000.0, 180_000)))
    }

    @Test(expected = IllegalStateException::class)
    fun cannotPauseBeforeStart() {
        meter().pause(0)
    }

    @Test
    fun haversineDistance() {
        // Sydney Town Hall to Central Station is about 1.1 km.
        val townHall = LocationFix(-33.8732, 151.2069, 5.0, 0)
        val central = LocationFix(-33.8832, 151.2063, 5.0, 0)
        assertEquals(1113.0, TripMeter.distanceMetres(townHall, central), 5.0)
    }

    @Test
    fun routeKeepsOnlyFixesUsedWhileRunning() {
        val m = meter()
        m.start(dayStart, 0)
        m.onLocation(fix(0.0, 1_000))
        m.onLocation(fix(50.0, 11_000, accuracy = 100.0)) // too inaccurate: skipped
        m.onLocation(fix(100.0, 21_000))
        m.pause(22_000)
        m.onLocation(fix(500.0, 30_000)) // paused: not part of the route
        m.resume(40_000)
        m.onLocation(fix(600.0, 41_000))
        val trip = m.stop(dayStart.plusSeconds(60), 50_000)
        assertEquals(3, trip.route.size)
        assertEquals(fix(100.0, 0).latitude, trip.route[1].latitude, 1e-9)
    }
}
