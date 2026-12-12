package au.taximeter.fare.holidays

import au.taximeter.fare.tariff.PublicHolidayCalendar
import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.LocalDate
import java.time.Month
import java.time.temporal.TemporalAdjusters

/**
 * State-wide NSW public holidays, worked out for any year from the rules in the Public Holidays
 * Act 2010 (NSW), so the meter needs no yearly update (KAN-26). Checked against the NSW Government
 * list for 2026 and 2027 (https://www.nsw.gov.au/about-nsw/public-holidays) on 2026-12-12.
 *
 * Not included: the August Bank Holiday (banks only, not a public holiday) and local public
 * holidays in parts of regional NSW.
 */
object NswPublicHolidays : PublicHolidayCalendar {
    /**
     * One-off holidays declared on top of the Act. The NSW Government added a holiday on the Monday
     * after Anzac Day in 2026 and 2027, when Anzac Day falls on a weekend.
     */
    private val declared = setOf(
        LocalDate.of(2026, 4, 27),
        LocalDate.of(2027, 4, 26),
    )

    private val cache = HashMap<Int, Set<LocalDate>>()

    override fun isPublicHoliday(date: LocalDate): Boolean = date in holidaysIn(date.year)

    /** Every state-wide public holiday in [year]. */
    @Synchronized
    fun holidaysIn(year: Int): Set<LocalDate> = cache.getOrPut(year) { compute(year) }

    private fun compute(year: Int): Set<LocalDate> {
        val days = sortedSetOf<LocalDate>()

        // New Year's Day, plus the next Monday when it falls on a weekend.
        val newYear = LocalDate.of(year, Month.JANUARY, 1)
        days += newYear
        if (newYear.isWeekend()) days += newYear.nextMonday()

        // Australia Day moves to the Monday when 26 January is a weekend.
        val australiaDay = LocalDate.of(year, Month.JANUARY, 26)
        days += if (australiaDay.isWeekend()) australiaDay.nextMonday() else australiaDay

        // Easter: Good Friday to Easter Monday.
        val easter = easterSunday(year)
        days += easter.minusDays(2)
        days += easter.minusDays(1)
        days += easter
        days += easter.plusDays(1)

        // Anzac Day stays on 25 April, even on a weekend.
        days += LocalDate.of(year, Month.APRIL, 25)

        // King's Birthday: second Monday in June. Labour Day: first Monday in October.
        days += LocalDate.of(year, Month.JUNE, 1).with(TemporalAdjusters.dayOfWeekInMonth(2, MONDAY))
        days += LocalDate.of(year, Month.OCTOBER, 1).with(TemporalAdjusters.firstInMonth(MONDAY))

        // Christmas and Boxing Day, with extra weekdays when either falls on a weekend.
        val christmas = LocalDate.of(year, Month.DECEMBER, 25)
        val boxingDay = christmas.plusDays(1)
        days += christmas
        days += boxingDay
        when (christmas.dayOfWeek) {
            SATURDAY -> { days += christmas.plusDays(2); days += christmas.plusDays(3) } // Mon 27, Tue 28
            SUNDAY -> days += christmas.plusDays(2) // Tue 27 (Boxing Day is Monday)
            DayOfWeek.FRIDAY -> days += christmas.plusDays(3) // Boxing Day Saturday: Mon 28
            else -> Unit
        }

        days += declared.filter { it.year == year }
        return days
    }

    private fun LocalDate.isWeekend() = dayOfWeek == SATURDAY || dayOfWeek == SUNDAY

    private fun LocalDate.nextMonday(): LocalDate = with(TemporalAdjusters.next(MONDAY))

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
}
