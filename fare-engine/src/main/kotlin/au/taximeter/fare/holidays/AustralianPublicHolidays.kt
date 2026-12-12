package au.taximeter.fare.holidays

import au.taximeter.fare.tariff.PublicHolidayCalendar
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.TUESDAY
import java.time.LocalDate
import java.time.Month
import java.time.Month.APRIL
import java.time.Month.AUGUST
import java.time.Month.JANUARY
import java.time.Month.JUNE
import java.time.Month.MARCH
import java.time.Month.MAY
import java.time.Month.NOVEMBER
import java.time.Month.OCTOBER
import java.time.Month.SEPTEMBER
import java.time.temporal.TemporalAdjusters

/**
 * State-wide public holidays for each Australian state and territory, worked out for any year from
 * each state's rules, so the meter needs no yearly update (KAN-26, KAN-27). Used to pick holiday
 * tariffs and day-before-holiday charges.
 *
 * Checked on 2026-12-12 against the NSW Government list for 2026 and 2027
 * (https://www.nsw.gov.au/about-nsw/public-holidays) and the Fair Work Ombudsman list for 2027
 * (https://www.fairwork.gov.au/employment-conditions/public-holidays/2027-public-holidays).
 *
 * Not included: local or regional holidays (Royal Queensland Show, Royal Hobart Regatta and so on),
 * bank-only holidays, and part-day holidays such as Christmas Eve from 7pm in SA and the NT.
 * Where a holiday on a weekend moves to a weekday, both days count, since weekend tariffs already
 * apply on the weekend day.
 */
object AustralianPublicHolidays {
    /** The calendar for a state or territory code such as `NSW` or `VIC`. */
    fun forState(state: String): PublicHolidayCalendar = calendar(state)

    /** Every state-wide public holiday in [year] for [state]. */
    fun holidaysIn(state: String, year: Int): Set<LocalDate> = calendar(state).holidaysIn(year)

    /** State codes that have a calendar. */
    val states: Set<String> get() = calendars.keys

    private fun calendar(state: String): StateHolidays = calendars[state.uppercase()]
        ?: throw IllegalArgumentException("No public holiday calendar for '$state'")

    private val common: List<Rule> = listOf(
        Fixed(JANUARY, 1, Substitute.ADD_MONDAY_IF_WEEKEND), // New Year's Day
        Fixed(JANUARY, 26, Substitute.ADD_MONDAY_IF_WEEKEND), // Australia Day
        Easter(-2), // Good Friday
        Easter(1), // Easter Monday
        ChristmasAndBoxingDay,
    )
    private val easterWeekend: List<Rule> = listOf(Easter(-1), Easter(0))
    private val kingsBirthdayJune = NthWeekday(JUNE, 2, MONDAY)

    private val calendars: Map<String, StateHolidays> = listOf(
        StateHolidays(
            "NSW",
            common + easterWeekend + listOf(
                Fixed(APRIL, 25),
                kingsBirthdayJune,
                NthWeekday(OCTOBER, 1, MONDAY), // Labour Day
                // Extra state-wide holiday declared for the Monday after Anzac Day in 2026 and 2027.
                Declared(LocalDate.of(2026, 4, 27), LocalDate.of(2027, 4, 26)),
            ),
        ),
        StateHolidays(
            "VIC",
            common + easterWeekend + listOf(
                NthWeekday(MARCH, 2, MONDAY), // Labour Day
                Fixed(APRIL, 25),
                kingsBirthdayJune,
                NthWeekday(NOVEMBER, 1, TUESDAY), // Melbourne Cup (metropolitan Melbourne)
                // Friday before the AFL Grand Final, set each year once the AFL fixes the date.
                Declared(LocalDate.of(2026, 9, 25)),
            ),
        ),
        StateHolidays(
            "QLD",
            common + easterWeekend + listOf(
                Fixed(APRIL, 25, Substitute.ADD_MONDAY_IF_SUNDAY),
                NthWeekday(MAY, 1, MONDAY), // Labour Day
                NthWeekday(OCTOBER, 1, MONDAY), // King's Birthday
            ),
        ),
        StateHolidays(
            "SA",
            common + easterWeekend + listOf(
                NthWeekday(MARCH, 2, MONDAY), // Adelaide Cup Day
                Fixed(APRIL, 25),
                kingsBirthdayJune,
                NthWeekday(OCTOBER, 1, MONDAY), // Labour Day
            ),
        ),
        StateHolidays(
            "WA",
            common + listOf(
                Easter(0),
                NthWeekday(MARCH, 1, MONDAY), // Labour Day
                Fixed(APRIL, 25, Substitute.ADD_MONDAY_IF_WEEKEND),
                NthWeekday(JUNE, 1, MONDAY), // Western Australia Day
                LastWeekday(SEPTEMBER, MONDAY), // King's Birthday (most of WA)
            ),
        ),
        StateHolidays(
            "TAS",
            common + listOf(
                NthWeekday(MARCH, 2, MONDAY), // Eight Hours Day
                Fixed(APRIL, 25),
                kingsBirthdayJune,
            ),
        ),
        StateHolidays(
            "ACT",
            common + easterWeekend + listOf(
                NthWeekday(MARCH, 2, MONDAY), // Canberra Day
                Fixed(APRIL, 25, Substitute.ADD_MONDAY_IF_WEEKEND),
                MondayOnOrAfter(MAY, 27), // Reconciliation Day
                kingsBirthdayJune,
                NthWeekday(OCTOBER, 1, MONDAY), // Labour Day
            ),
        ),
        StateHolidays(
            "NT",
            common + easterWeekend + listOf(
                Fixed(APRIL, 25, Substitute.ADD_MONDAY_IF_SUNDAY),
                NthWeekday(MAY, 1, MONDAY), // May Day
                kingsBirthdayJune,
                NthWeekday(AUGUST, 1, MONDAY), // Picnic Day
            ),
        ),
    ).associateBy { it.state }

    /** Easter Sunday in the Gregorian calendar (anonymous Gregorian algorithm). */
    internal fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    private enum class Substitute { NONE, ADD_MONDAY_IF_WEEKEND, ADD_MONDAY_IF_SUNDAY }

    private sealed interface Rule {
        fun datesIn(year: Int): List<LocalDate>
    }

    private class Fixed(val month: Month, val day: Int, val substitute: Substitute = Substitute.NONE) : Rule {
        override fun datesIn(year: Int): List<LocalDate> {
            val date = LocalDate.of(year, month, day)
            val addMonday = when (substitute) {
                Substitute.NONE -> false
                Substitute.ADD_MONDAY_IF_WEEKEND -> date.dayOfWeek == SATURDAY || date.dayOfWeek == SUNDAY
                Substitute.ADD_MONDAY_IF_SUNDAY -> date.dayOfWeek == SUNDAY
            }
            return if (addMonday) listOf(date, date.with(TemporalAdjusters.next(MONDAY))) else listOf(date)
        }
    }

    private class Easter(val daysFromSunday: Long) : Rule {
        override fun datesIn(year: Int) = listOf(easterSunday(year).plusDays(daysFromSunday))
    }

    private class NthWeekday(val month: Month, val n: Int, val day: DayOfWeek) : Rule {
        override fun datesIn(year: Int) =
            listOf(LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day)))
    }

    private class LastWeekday(val month: Month, val day: DayOfWeek) : Rule {
        override fun datesIn(year: Int) = listOf(LocalDate.of(year, month, 1).with(TemporalAdjusters.lastInMonth(day)))
    }

    private class MondayOnOrAfter(val month: Month, val day: Int) : Rule {
        override fun datesIn(year: Int) =
            listOf(LocalDate.of(year, month, day).with(TemporalAdjusters.nextOrSame(MONDAY)))
    }

    private class Declared(vararg val dates: LocalDate) : Rule {
        override fun datesIn(year: Int) = dates.filter { it.year == year }
    }

    /** Christmas and Boxing Day, plus extra weekdays when either falls on a weekend. */
    private object ChristmasAndBoxingDay : Rule {
        override fun datesIn(year: Int): List<LocalDate> {
            val christmas = LocalDate.of(year, Month.DECEMBER, 25)
            val extra = when (christmas.dayOfWeek) {
                SATURDAY -> listOf(christmas.plusDays(2), christmas.plusDays(3)) // Mon 27, Tue 28
                SUNDAY -> listOf(christmas.plusDays(2)) // Tue 27 (Boxing Day is Monday)
                FRIDAY -> listOf(christmas.plusDays(3)) // Boxing Day Saturday: Mon 28
                else -> emptyList()
            }
            return listOf(christmas, christmas.plusDays(1)) + extra
        }
    }

    private class StateHolidays(val state: String, private val rules: List<Rule>) : PublicHolidayCalendar {
        private val cache = HashMap<Int, Set<LocalDate>>()

        override fun isPublicHoliday(date: LocalDate): Boolean = date in holidaysIn(date.year)

        @Synchronized
        fun holidaysIn(year: Int): Set<LocalDate> =
            cache.getOrPut(year) { rules.flatMap { it.datesIn(year) }.toSortedSet() }
    }
}
