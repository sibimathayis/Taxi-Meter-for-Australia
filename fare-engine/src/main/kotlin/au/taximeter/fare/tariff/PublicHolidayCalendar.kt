package au.taximeter.fare.tariff

import java.time.LocalDate

/**
 * Tells the fare engine which dates are public holidays. The app supplies this, because the
 * holiday list changes every year and some holidays are regional.
 */
fun interface PublicHolidayCalendar {
    fun isPublicHoliday(date: LocalDate): Boolean

    companion object {
        /** A calendar with no public holidays. */
        val NONE = PublicHolidayCalendar { false }

        /** A calendar made from a fixed list of dates. */
        fun of(vararg dates: LocalDate): PublicHolidayCalendar = of(dates.toSet())

        fun of(dates: Set<LocalDate>): PublicHolidayCalendar = PublicHolidayCalendar { it in dates }
    }
}
