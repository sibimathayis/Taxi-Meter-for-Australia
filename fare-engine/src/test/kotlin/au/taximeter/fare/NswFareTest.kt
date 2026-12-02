package au.taximeter.fare

import au.taximeter.fare.tariff.PublicHolidayCalendar
import au.taximeter.fare.tariff.TariffLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

// Expected values are worked out by hand from the rates in tariffs/nsw.json.
// 2026-12-01 is a Tuesday, 2026-12-04 a Friday, 2026-12-06 a Sunday.
class NswFareTest {
    private val nsw = TariffLoader.forState("NSW")

    private fun at(text: String) = LocalDateTime.parse(text)

    @Test
    fun typicalDayTrip() {
        val fare = nsw.estimate("urban", at("2026-12-01T10:00"), distanceKm = 10.0)
        assertEquals("day", fare.distanceRateId)
        assertEquals(Money(517), fare.hiringCharge)
        assertEquals(Money(2_610), fare.distanceCharge)
        assertEquals(emptyList<Charge>(), fare.extraCharges)
        assertEquals(Money(3_127), fare.total)
    }

    @Test
    fun dayTripPastTwelveKmUsesLowerRateAfterTwelveKm() {
        // 12 km at $2.61 + 8 km at $2.37 = $31.32 + $18.96
        val fare = nsw.estimate("urban", at("2026-12-01T10:00"), distanceKm = 20.0)
        assertEquals(Money(5_028), fare.distanceCharge)
        assertEquals(Money(5_545), fare.total)
    }

    @Test
    fun weekdayNightTripUsesNightRateWithoutPeakCharge() {
        val fare = nsw.estimate("urban", at("2026-12-01T23:00"), distanceKm = 10.0)
        assertEquals("night", fare.distanceRateId)
        assertEquals(Money(3_100), fare.distanceCharge)
        assertEquals(emptyList<Charge>(), fare.extraCharges)
        assertEquals(Money(3_617), fare.total)
    }

    @Test
    fun fridayNightTripAddsPeakCharge() {
        val fare = nsw.estimate("urban", at("2026-12-04T23:00"), distanceKm = 10.0)
        assertEquals("night", fare.distanceRateId)
        assertEquals(listOf(Charge("Peak time hiring charge", Money(265))), fare.extraCharges)
        assertEquals(Money(3_882), fare.total)
    }

    @Test
    fun earlySaturdayMorningIsStillFridayNightPeak() {
        val fare = nsw.estimate("urban", at("2026-12-05T05:59"), distanceKm = 10.0)
        assertEquals("night", fare.distanceRateId)
        assertEquals(1, fare.extraCharges.size)
    }

    @Test
    fun sixAmIsDayRate() {
        val fare = nsw.estimate("urban", at("2026-12-05T06:00"), distanceKm = 10.0)
        assertEquals("day", fare.distanceRateId)
        assertEquals(emptyList<Charge>(), fare.extraCharges)
    }

    @Test
    fun nightBeforePublicHolidayAddsPeakCharge() {
        val christmas = PublicHolidayCalendar.of(LocalDate.parse("2026-12-25"))
        val christmasEve = at("2026-12-24T22:30") // a Thursday
        assertEquals(1, nsw.estimate("urban", christmasEve, 10.0, holidays = christmas).extraCharges.size)
        assertEquals(0, nsw.estimate("urban", christmasEve, 10.0).extraCharges.size)
    }

    @Test
    fun waitingTimeTrip() {
        // 5 km at $2.61 = $13.05, plus 10 minutes at $1.13 = $11.30
        val fare = nsw.estimate("urban", at("2026-12-01T10:00"), distanceKm = 5.0, waitingMinutes = 10.0)
        assertEquals(Money(1_305), fare.distanceCharge)
        assertEquals(Money(1_130), fare.waitingCharge)
        assertEquals(Money(2_952), fare.total)
    }

    @Test
    fun partCentsAreDroppedSoTheMaximumIsNeverExceeded() {
        // 90 s at $1.13/min = $1.695
        val fare = nsw.estimate("urban", at("2026-12-01T10:00"), distanceKm = 0.0, waitingMinutes = 1.5)
        assertEquals(Money(169), fare.waitingCharge)
    }

    @Test
    fun countryWeekdayTripUsesHigherRateAfterTwelveKm() {
        // $5.29 + 12 km at $2.49 + 8 km at $3.41
        val fare = nsw.estimate("country", at("2026-12-01T10:00"), distanceKm = 20.0)
        assertEquals(Money(6_245), fare.total)
    }

    @Test
    fun countrySundayTripUsesHolidayRate() {
        // $5.29 + 12 km at $2.97 + 8 km at $4.07
        val fare = nsw.estimate("country", at("2026-12-06T10:00"), distanceKm = 20.0)
        assertEquals("holiday", fare.distanceRateId)
        assertEquals(Money(7_349), fare.total)
    }

    @Test
    fun countryPublicHolidayUsesHolidayRate() {
        val boxingDayObserved = PublicHolidayCalendar.of(LocalDate.parse("2026-12-28"))
        val fare = nsw.estimate("country", at("2026-12-28T12:00"), 5.0, holidays = boxingDayObserved)
        assertEquals("holiday", fare.distanceRateId)
    }

    @Test
    fun countrySundayNightUsesNightRate() {
        assertEquals("night", nsw.estimate("country", at("2026-12-06T22:00"), 5.0).distanceRateId)
    }

    @Test
    fun countryHasNoPeakCharge() {
        assertEquals(emptyList<Charge>(), nsw.estimate("country", at("2026-12-04T23:00"), 5.0).extraCharges)
    }

    @Test
    fun meterChargesSlowMovementAsWaitingTime() {
        val meter = FareMeter(nsw.area("urban"), nsw.speedThresholdKmh, at("2026-12-01T10:00"))
        meter.record(distanceMetres = 100.0, durationSeconds = 60.0) // 6 km/h: waiting
        meter.record(distanceMetres = 1_000.0, durationSeconds = 60.0) // 60 km/h: distance
        val fare = meter.fare()
        assertEquals(Money(113), fare.waitingCharge)
        assertEquals(Money(261), fare.distanceCharge)
        assertEquals(1.1, meter.distanceKm, 1e-9)
        assertEquals(1.0, meter.chargedDistanceKm, 1e-9)
        assertEquals(60.0, meter.waitingTimeSeconds, 1e-9)
    }

    @Test
    fun exactlyTwentySixKmhIsChargedByDistance() {
        val meter = FareMeter(nsw.area("urban"), nsw.speedThresholdKmh, at("2026-12-01T10:00"))
        meter.record(distanceMetres = 260.0, durationSeconds = 36.0)
        assertEquals(Money(0), meter.fare().waitingCharge)
        assertTrue(meter.fare().distanceCharge > Money(0))
    }

    @Test
    fun segmentCrossingTwelveKmIsSplitBetweenRates() {
        val meter = FareMeter(nsw.area("urban"), nsw.speedThresholdKmh, at("2026-12-01T10:00"))
        meter.recordDistance(11.0)
        meter.record(distanceMetres = 2_000.0, durationSeconds = 60.0) // 11 km to 13 km
        // 12 km at $2.61 + 1 km at $2.37
        assertEquals(Money(3_369), meter.fare().distanceCharge)
    }

    @Test
    fun fareBuildsUpFromManySmallGpsUpdates() {
        val meter = FareMeter(nsw.area("urban"), nsw.speedThresholdKmh, at("2026-12-01T10:00"))
        repeat(1_000) { meter.record(distanceMetres = 10.0, durationSeconds = 1.0) } // 36 km/h for 10 km
        assertEquals(Money(2_610), meter.fare().distanceCharge)
    }

    @Test
    fun instantIsConvertedToSydneyTime() {
        // 12:30 UTC on Friday 4 Dec is 11:30pm Friday in Sydney (AEDT, UTC+11).
        val meter = FareMeter(nsw, "urban", Instant.parse("2026-12-04T12:30:00Z"))
        assertEquals(at("2026-12-04T23:30"), meter.startedAt)
        assertEquals("night", meter.distanceRate.id)
        assertEquals(1, meter.fare().extraCharges.size)
    }

    @Test
    fun newTripIsJustTheHiringCharge() {
        val meter = FareMeter(nsw, "urban", Instant.parse("2026-12-01T00:00:00Z"))
        assertEquals(Money(517), meter.fare().total)
    }
}
