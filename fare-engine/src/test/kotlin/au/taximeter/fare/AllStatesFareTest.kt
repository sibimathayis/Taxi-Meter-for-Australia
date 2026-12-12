package au.taximeter.fare

import au.taximeter.fare.holidays.AustralianPublicHolidays
import au.taximeter.fare.tariff.TariffEditor
import au.taximeter.fare.tariff.TariffLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Fares for every state and territory (KAN-27), worked by hand from each state's published rates. */
class AllStatesFareTest {
    private val states = listOf("NSW", "VIC", "QLD", "SA", "WA", "TAS", "ACT", "NT")

    private fun fare(state: String, area: String, at: String, km: Double, waitingMin: Double = 0.0) =
        TariffLoader.forState(state).estimate(
            area, LocalDateTime.parse(at), km, waitingMin, AustralianPublicHolidays.forState(state),
        )

    @Test
    fun everyBundledTariffLoadsAndPassesTheEditorChecks() {
        for (state in states) {
            val text = TariffLoader.bundledText(state)
            assertNull(state, TariffEditor.problemWith(text, state))
            assertEquals(state, TariffLoader.parse(text).state)
        }
    }

    @Test
    fun melbourneDayOvernightAndPeak() {
        // Wednesday 10am, 10 km and 2 minutes waiting: 5.25 + 20.37 + 1.43 (1.426).
        val day = fare("VIC", "metro", "2026-12-09T10:00", 10.0, 2.0)
        assertEquals("day", day.distanceRateId)
        assertEquals(Money(525), day.hiringCharge)
        assertEquals(Money(2037), day.distanceCharge)
        // Wednesday 8pm: overnight flagfall and rates.
        val overnight = fare("VIC", "metro", "2026-12-09T20:00", 10.0, 2.0)
        assertEquals("overnight", overnight.distanceRateId)
        assertEquals(Money(655), overnight.hiringCharge)
        assertEquals(Money(2265), overnight.distanceCharge)
        // Saturday 1am (Friday night peak) and Christmas Day both use the peak tariff.
        assertEquals("peak", fare("VIC", "metro", "2026-12-12T01:00", 1.0).distanceRateId)
        assertEquals("peak", fare("VIC", "metro", "2026-12-25T13:00", 1.0).distanceRateId)
        assertEquals(Money(780), fare("VIC", "metro", "2026-12-31T19:00", 1.0).hiringCharge)
    }

    @Test
    fun victorianRegionalFeesAreChargedOnce() {
        // Saturday 2am: both late-night windows match, but the fee is charged once.
        val f = fare("VIC", "regional", "2026-12-12T02:00", 1.0)
        assertEquals(listOf(Charge("Late-night fee", Money(430))), f.extraCharges)
        // Christmas Eve 8pm: late-night is not on (Thursday before midnight) but the holiday fee is.
        assertEquals(listOf("Holiday fee"), fare("VIC", "regional", "2026-12-24T20:00", 1.0).extraCharges.map { it.name })
    }

    @Test
    fun queenslandFlagfallChangesAfterSevenPmAndOnWeekends() {
        assertEquals(Money(380), fare("QLD", "seq", "2026-12-09T08:00", 5.0).hiringCharge)
        assertEquals(Money(620), fare("QLD", "seq", "2026-12-09T19:30", 5.0).hiringCharge)
        assertEquals(Money(620), fare("QLD", "seq", "2026-12-12T12:00", 5.0).hiringCharge)
        // Labour Day 2027 (Monday 3 May) is a public holiday in Queensland.
        assertEquals(Money(620), fare("QLD", "seq", "2027-05-03T12:00", 5.0).hiringCharge)
        assertEquals(Money(1385), fare("QLD", "seq", "2026-12-09T08:00", 5.0).distanceCharge)
        assertEquals(Money(1440), fare("QLD", "regional", "2026-12-09T08:00", 5.0).distanceCharge)
    }

    @Test
    fun adelaideNightRatePeakFeeAndLevy() {
        val f = fare("SA", "metro", "2026-12-13T02:00", 10.0) // Sunday 2am
        assertEquals("night", f.distanceRateId)
        assertEquals(Money(540), f.hiringCharge)
        assertEquals(Money(2700), f.distanceCharge)
        assertEquals(listOf(Charge("Peak period fee", Money(250))), f.extraCharges)
        assertEquals("2.10", TariffLoader.forState("SA").levies.single().amount.toPlainString())
        // Adelaide Cup Day 2027 (Monday 8 March) is charged at the night rate.
        assertEquals("night", fare("SA", "metro", "2027-03-08T10:00", 1.0).distanceRateId)
    }

    @Test
    fun perthSurcharges() {
        assertEquals(Money(560), fare("WA", "metro", "2026-12-09T10:00", 1.0).hiringCharge)
        val sunday1am = fare("WA", "metro", "2026-12-13T01:00", 1.0)
        assertEquals(Money(800), sunday1am.hiringCharge)
        assertEquals(listOf("Ultra-peak surcharge"), sunday1am.extraCharges.map { it.name })
        assertEquals(listOf("Christmas Day surcharge"), fare("WA", "metro", "2026-12-25T12:00", 1.0).extraCharges.map { it.name })
        // 10 minutes waiting at $63 an hour.
        assertEquals(Money(1050), fare("WA", "metro", "2026-12-09T10:00", 0.0, 10.0).waitingCharge)
    }

    @Test
    fun tasmaniaSecondTariffAndLateNightSurcharge() {
        assertEquals(Money(1235), fare("TAS", "urban", "2026-12-09T10:00", 5.0).distanceCharge)
        val saturdayNight = fare("TAS", "urban", "2026-12-12T23:00", 5.0)
        assertEquals(Money(1480), saturdayNight.distanceCharge)
        assertEquals(listOf(Charge("Late-night surcharge", Money(400))), saturdayNight.extraCharges)
    }

    @Test
    fun canberraNightWeekendAndHolidays() {
        assertEquals("day", fare("ACT", "canberra", "2026-12-09T20:59", 1.0).distanceRateId)
        assertEquals("night", fare("ACT", "canberra", "2026-12-09T21:00", 1.0).distanceRateId)
        // Reconciliation Day 2027 (Monday 31 May).
        assertEquals("night", fare("ACT", "canberra", "2027-05-31T12:00", 1.0).distanceRateId)
        assertEquals(Money(615), fare("ACT", "canberra", "2027-05-31T12:00", 1.0).hiringCharge)
    }

    @Test
    fun darwinRates() {
        val day = fare("NT", "darwin", "2026-12-09T10:00", 10.0, 1.0)
        assertEquals(Money(590), day.hiringCharge)
        assertEquals(Money(1950), day.distanceCharge)
        assertEquals(Money(115), day.waitingCharge)
        val night = fare("NT", "darwin", "2026-12-09T19:00", 10.0)
        assertEquals(Money(710), night.hiringCharge)
        assertEquals(Money(2380), night.distanceCharge)
        // Picnic Day 2027 (Monday 2 August).
        assertEquals("night", fare("NT", "alice", "2027-08-02T10:00", 1.0).distanceRateId)
    }

    @Test
    fun editorListsPerRateFlagfalls() {
        val labels = TariffEditor.amounts(TariffLoader.bundledText("VIC")).map { it.group + ": " + it.label }
        assertTrue(labels.toString(), "Melbourne Metropolitan and Urban: Overnight flagfall" in labels)
        assertTrue(labels.toString(), "Melbourne Metropolitan and Urban: Peak waiting time per minute" in labels)
    }
}
