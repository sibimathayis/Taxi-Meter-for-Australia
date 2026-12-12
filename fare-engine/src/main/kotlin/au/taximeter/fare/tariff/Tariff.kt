package au.taximeter.fare.tariff

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId

/** All fare rules for one state or territory, loaded from a tariff file by [TariffLoader]. */
class StateTariff(
    /** State code, for example `NSW`. */
    val state: String,
    /** Time zone that the time windows in this tariff are written in. */
    val timeZone: ZoneId,
    /** Where the rates came from, so they can be checked when they change. */
    val source: String,
    /** At or above this speed the meter charges distance; below it, waiting time. */
    val speedThresholdKmh: Int,
    /** Fixed government levies added to every trip in this state, such as the NSW levy of $1.32. */
    val levies: List<Levy>,
    /** Fare areas keyed by id, for example `urban` and `country`. */
    val areas: Map<String, AreaTariff>,
) {
    /** Returns the area with this id, for example `urban`. */
    fun area(id: String): AreaTariff =
        areas[id] ?: throw IllegalArgumentException("$state has no fare area '$id'. Known areas: ${areas.keys}")
}

/** The rates for one fare area of a state, for example NSW Urban. */
class AreaTariff(
    val id: String,
    val name: String,
    /** Flagfall, charged once at the start of every hiring. */
    val hiringCharge: BigDecimal,
    /** Dollars per minute while the vehicle is below the speed threshold. */
    val waitingPerMinute: BigDecimal,
    /** Flagfall by distance rate id, where a rate has its own (for example a night tariff flagfall). */
    val hiringChargeByRate: Map<String, BigDecimal> = emptyMap(),
    /** Waiting rate by distance rate id, where a rate has its own. */
    val waitingPerMinuteByRate: Map<String, BigDecimal> = emptyMap(),
    /** Distance rates keyed by id, for example `day` and `night`. */
    val distanceRates: Map<String, DistanceRate>,
    /** Rate used when no [distanceRateRules] entry matches the start of the trip. */
    val defaultDistanceRate: DistanceRate,
    /** Checked in order; the first rule whose window contains the trip start picks the rate. */
    val distanceRateRules: List<DistanceRateRule>,
    /** Charges added on top of [hiringCharge] when the trip starts inside their window. */
    val extraHiringCharges: List<ExtraHiringCharge>,
) {
    /** The distance rate for a trip that starts at [start]. */
    fun distanceRateAt(start: LocalDateTime, holidays: PublicHolidayCalendar): DistanceRate =
        distanceRateRules.firstOrNull { it.window.contains(start, holidays) }?.rate ?: defaultDistanceRate

    /** Flagfall for a trip on [rate]. */
    fun hiringChargeFor(rate: DistanceRate): BigDecimal = hiringChargeByRate[rate.id] ?: hiringCharge

    /** Waiting rate per minute for a trip on [rate]. */
    fun waitingPerMinuteFor(rate: DistanceRate): BigDecimal = waitingPerMinuteByRate[rate.id] ?: waitingPerMinute

    /**
     * The extra hiring charges that apply to a trip that starts at [start]. Charges with the same
     * name are charged once, so one fee can have several windows (for example a late-night fee
     * from 7pm on Fridays and Saturdays and from midnight on other days).
     */
    fun extraHiringChargesAt(start: LocalDateTime, holidays: PublicHolidayCalendar): List<ExtraHiringCharge> =
        extraHiringCharges.filter { it.window.contains(start, holidays) }.distinctBy { it.name }
}

/**
 * A per-kilometre rate that can change with distance, for example $2.61/km for the first 12 km
 * and $2.37/km after that. [bands] are sorted by [RateBand.fromKm] and the first starts at 0 km.
 */
class DistanceRate(val id: String, val bands: List<RateBand>) {
    init {
        require(bands.isNotEmpty() && bands.first().fromKm == 0) { "Distance rate '$id' must have a band from 0 km" }
        require(bands.zipWithNext().all { (a, b) -> a.fromKm < b.fromKm }) { "Distance rate '$id' bands must be in increasing order" }
    }

    /** The rate per km that applies at [km] into the trip. */
    fun perKmAt(km: BigDecimal): BigDecimal = bands.last { BigDecimal(it.fromKm) <= km }.perKm
}

/**
 * A fixed amount the government charges on every trip, for example the NSW Passenger Service
 * Levy ($1.20 plus GST, so $1.32). Not metered: the trip summary adds it to the total.
 */
class Levy(val name: String, val amount: BigDecimal)

class RateBand(val fromKm: Int, val perKm: BigDecimal)

class DistanceRateRule(val rate: DistanceRate, val window: TimeWindow)

class ExtraHiringCharge(val name: String, val amount: BigDecimal, val window: TimeWindow)

/**
 * A daily window, such as 10pm to 6am, that starts on certain days. A window whose [to] is not
 * after [from] runs past midnight into the next day: 10pm Friday to 6am is open at 2am Saturday.
 * One with [from] equal to [to], such as 00:00 to 00:00, is the whole day. [dates] are days of the
 * year it also starts on, such as Christmas Day.
 */
class TimeWindow(
    val days: Set<DayOfWeek>,
    val onPublicHolidays: Boolean,
    val onDayBeforePublicHoliday: Boolean,
    val from: LocalTime,
    val to: LocalTime,
    val dates: Set<MonthDay> = emptySet(),
) {
    fun contains(at: LocalDateTime, holidays: PublicHolidayCalendar): Boolean {
        val time = at.toLocalTime()
        val date = at.toLocalDate()
        return if (from < to) {
            time >= from && time < to && startsOn(date, holidays)
        } else {
            (time >= from && startsOn(date, holidays)) ||
                (time < to && startsOn(date.minusDays(1), holidays))
        }
    }

    private fun startsOn(date: LocalDate, holidays: PublicHolidayCalendar): Boolean =
        date.dayOfWeek in days ||
            MonthDay.from(date) in dates ||
            (onPublicHolidays && holidays.isPublicHoliday(date)) ||
            (onDayBeforePublicHoliday && holidays.isPublicHoliday(date.plusDays(1)))
}
