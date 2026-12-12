package au.taximeter.fare.holidays

import au.taximeter.fare.estimate
import au.taximeter.fare.tariff.TariffLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class AustralianPublicHolidaysTest {
    private val NswPublicHolidays = AustralianPublicHolidays.forState("NSW")

    private fun dates(vararg s: String) = s.map(LocalDate::parse).toSortedSet()

    /** The NSW Government list for 2026 (nsw.gov.au/about-nsw/public-holidays, checked 2026-12-12). */
    @Test
    fun matches2026GovernmentList() {
        assertEquals(
            dates(
                "2026-01-01", "2026-01-26", "2026-04-03", "2026-04-04", "2026-04-05", "2026-04-06",
                "2026-04-25", "2026-04-27", "2026-06-08", "2026-10-05", "2026-12-25", "2026-12-26", "2026-12-28",
            ),
            AustralianPublicHolidays.holidaysIn("NSW", 2026),
        )
    }

    @Test
    fun matches2027GovernmentList() {
        assertEquals(
            dates(
                "2027-01-01", "2027-01-26", "2027-03-26", "2027-03-27", "2027-03-28", "2027-03-29",
                "2027-04-25", "2027-04-26", "2027-06-14", "2027-10-04", "2027-12-25", "2027-12-26",
                "2027-12-27", "2027-12-28",
            ),
            AustralianPublicHolidays.holidaysIn("NSW", 2027),
        )
    }

    @Test
    fun australiaDayOnAWeekendAddsMonday() {
        // 26 January 2025 was a Sunday, so Monday 27 January was the holiday.
        assertTrue(NswPublicHolidays.isPublicHoliday(LocalDate.parse("2025-01-27")))
    }

    @Test
    fun christmasOnSundayAddsTuesday() {
        // 2022: Christmas Sunday, Boxing Day Monday, extra Tuesday 27th.
        assertTrue(NswPublicHolidays.isPublicHoliday(LocalDate.parse("2022-12-27")))
    }

    @Test
    fun bankHolidayIsNotAPublicHoliday() {
        assertFalse(NswPublicHolidays.isPublicHoliday(LocalDate.parse("2026-08-03")))
    }

    @Test
    fun easterDates() {
        assertEquals(LocalDate.parse("2026-04-05"), AustralianPublicHolidays.easterSunday(2026))
        assertEquals(LocalDate.parse("2028-04-16"), AustralianPublicHolidays.easterSunday(2028))
    }

    private val nsw = TariffLoader.forState("NSW")

    @Test
    fun countryHolidayRateAppliesOnGoodFriday() {
        val fare = nsw.estimate("country", LocalDateTime.parse("2026-04-03T10:00"), 5.0, holidays = NswPublicHolidays)
        assertEquals("holiday", fare.distanceRateId)
        val ordinaryFriday = nsw.estimate("country", LocalDateTime.parse("2026-04-10T10:00"), 5.0, holidays = NswPublicHolidays)
        assertEquals("day", ordinaryFriday.distanceRateId)
    }

    @Test
    fun urbanPeakChargeAppliesTheNightBeforeAPublicHoliday() {
        // Thursday 24 December 2026, 11pm: Christmas Day is next.
        val fare = nsw.estimate("urban", LocalDateTime.parse("2026-12-24T23:00"), 5.0, holidays = NswPublicHolidays)
        assertEquals(listOf("Peak time hiring charge"), fare.extraCharges.map { it.name })
        assertEquals("night", fare.distanceRateId)
        val ordinaryThursday = nsw.estimate("urban", LocalDateTime.parse("2026-12-17T23:00"), 5.0, holidays = NswPublicHolidays)
        assertTrue(ordinaryThursday.extraCharges.isEmpty())
    }

    private fun weekdays(state: String, year: Int) =
        AustralianPublicHolidays.holidaysIn(state, year).filter { it.dayOfWeek.value <= 5 }.toSortedSet()

    private fun weekdayDates(vararg s: String) = dates(*s).filter { it.dayOfWeek.value <= 5 }.toSortedSet()

    /** Weekday holidays from the Fair Work Ombudsman 2027 list (weekend days already get weekend tariffs). */
    @Test
    fun matchesFairWork2027WeekdayHolidays() {
        val expected = mapOf(
            "ACT" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29", "2027-04-26",
                "2027-05-31", "2027-06-14", "2027-10-04", "2027-12-27", "2027-12-28"),
            "NT" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-26", "2027-03-29", "2027-04-26", "2027-05-03",
                "2027-06-14", "2027-08-02", "2027-12-27", "2027-12-28"),
            "QLD" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-26", "2027-03-29", "2027-04-26", "2027-05-03",
                "2027-10-04", "2027-12-27", "2027-12-28"),
            "SA" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29", "2027-06-14",
                "2027-10-04", "2027-12-27", "2027-12-28"),
            "TAS" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29", "2027-06-14",
                "2027-12-27", "2027-12-28"),
            "VIC" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29", "2027-06-14",
                "2027-11-02", "2027-12-27", "2027-12-28"),
            "WA" to weekdayDates("2027-01-01", "2027-01-26", "2027-03-01", "2027-03-26", "2027-03-29", "2027-04-26",
                "2027-06-07", "2027-09-27", "2027-12-27", "2027-12-28"),
        )
        for ((state, dates) in expected) assertEquals(state, dates, weekdays(state, 2027))
    }

    @Test
    fun everyStateHasACalendar() {
        assertEquals(setOf("NSW", "VIC", "QLD", "SA", "WA", "TAS", "ACT", "NT"), AustralianPublicHolidays.states)
    }
}
