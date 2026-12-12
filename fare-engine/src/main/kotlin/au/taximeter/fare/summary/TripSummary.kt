package au.taximeter.fare.summary

import au.taximeter.fare.Money
import au.taximeter.fare.fees.AirportFee
import au.taximeter.fare.fees.FixedFare
import au.taximeter.fare.trip.CompletedTrip
import java.math.BigDecimal

/** Kinds of extra the driver can add by hand at the end of a trip. */
enum class ExtraKind(val label: String) {
    TOLL("Toll"),
    /** An airport's access fee passed on to the passenger, added automatically by location (KAN-30). */
    AIRPORT_FEE("Airport fee"),
    BOOKING_FEE("Booking fee"),
    OTHER("Other"),
}

/** An extra the driver added to the fare, such as a toll. Not metered, so not part of [CompletedTrip.fare]. */
data class Extra(val kind: ExtraKind, val amount: Money, val note: String = "") {
    init {
        require(amount > Money.ZERO) { "An extra must be more than \$0.00" }
        require(amount <= MAX_EXTRA) { "An extra can't be more than $MAX_EXTRA" }
    }

    /** What the summary shows, for example "Toll" or "Toll (Harbour Bridge)". */
    val label: String get() = if (note.isBlank()) kind.label else "${kind.label} (${note.trim()})"

    companion object {
        /** Upper limit on one extra, to catch typing mistakes like 5000 for 50.00. */
        val MAX_EXTRA = Money(99_999)
    }
}

/**
 * A fixed fare charged instead of the meter, such as $60 from Sydney Airport to the CBD (KAN-32). It includes
 * tolls, airport fees and levies.
 */
data class FixedFareCharge(val name: String, val amount: Money, val maxiTaxi: Boolean = false) {
    /** What the summary and receipt show, for example "Sydney Airport fixed fare (maxi-taxi)". */
    val label: String get() = if (maxiTaxi) "$name (maxi-taxi)" else name
}

/** One line of the fare breakdown, with an optional detail such as "3.20 km". */
data class SummaryLine(val label: String, val amount: Money, val detail: String? = null)

/**
 * The fare breakdown shown when a trip ends: the metered fare from the meter, the state's
 * government levies, plus extras the driver adds by hand. Immutable: adding or removing an extra returns a new summary.
 */
data class TripSummary(
    val trip: CompletedTrip,
    val extras: List<Extra> = emptyList(),
    /** Set when the trip is charged a fixed fare instead of the meter (KAN-32). */
    val fixedFare: FixedFareCharge? = null,
) {

    /** The tariff the trip was charged at, for example "Urban, night rate". */
    val tariff: String = "${trip.areaName}, ${trip.fare.distanceRateId} rate"

    /** Lines that make up the metered fare: flagfall, start-time charges, distance and waiting. */
    val meteredLines: List<SummaryLine> = buildList {
        add(SummaryLine("Flagfall", trip.fare.hiringCharge))
        trip.fare.extraCharges.forEach { add(SummaryLine(it.name, it.amount)) }
        add(SummaryLine("Distance", trip.fare.distanceCharge, formatKm(trip.chargedDistanceKm)))
        add(SummaryLine("Waiting time", trip.fare.waitingCharge, formatMinutes(trip.waitingSeconds)))
    }

    val meteredFare: Money = trip.fare.total

    /** Government levies on every trip, such as the NSW levy of $1.32. */
    val levyLines: List<SummaryLine> = trip.levies.map { SummaryLine(it.name, it.amount) }

    val leviesTotal: Money = trip.levies.fold(Money.ZERO) { sum, l -> sum + l.amount }

    val extraLines: List<SummaryLine> = extras.map { SummaryLine(it.label, it.amount) }

    val extrasTotal: Money = extras.fold(Money.ZERO) { sum, e -> sum + e.amount }

    /** The fixed fare as a line, or null when the trip is charged on the meter. */
    val fixedFareLine: SummaryLine? = fixedFare?.let { SummaryLine(it.label, it.amount) }

    /**
     * What the passenger pays. A fixed fare replaces the metered fare and levies; only extras the driver
     * adds (such as a cleaning fee) go on top.
     */
    val total: Money = (fixedFare?.amount ?: (meteredFare + leviesTotal)) + extrasTotal

    /**
     * Charges [fare] instead of the meter. Tolls and airport fees come off, since the fixed fare includes them.
     */
    fun withFixedFare(fare: FixedFare, maxiTaxi: Boolean = false): TripSummary = copy(
        fixedFare = FixedFareCharge(fare.name, fare.amount(maxiTaxi), maxiTaxi),
        extras = extras.filter { it.kind != ExtraKind.TOLL && it.kind != ExtraKind.AIRPORT_FEE },
    )

    /** Goes back to the metered fare. */
    fun withoutFixedFare(): TripSummary = copy(fixedFare = null)

    fun withExtra(extra: Extra): TripSummary = copy(extras = extras + extra)

    /** Adds each airport fee as its own extra, for example "Airport fee (Sydney Airport)", so each can be removed. */
    fun withAirportFees(fees: List<AirportFee>): TripSummary =
        fees.fold(this) { s, fee -> s.withExtra(Extra(ExtraKind.AIRPORT_FEE, fee.amount.coerceAtMost(Extra.MAX_EXTRA), fee.airport)) }

    fun withoutExtra(index: Int): TripSummary = copy(extras = extras.filterIndexed { i, _ -> i != index })

    companion object {
        private fun formatKm(km: Double) = String.format(java.util.Locale.ROOT, "%.2f km", km)

        private fun formatMinutes(seconds: Double): String {
            val s = seconds.toLong().coerceAtLeast(0)
            return String.format(java.util.Locale.ROOT, "%d:%02d min", s / 60, s % 60)
        }
    }
}

/**
 * Reads an amount the driver typed, such as `12`, `12.5`, `$12.50` or `1,200.00`.
 * Returns null if it is not a dollar amount with at most two decimal places.
 */
fun parseDollars(text: String): Money? {
    val cleaned = text.trim().removePrefix("$").replace(",", "").trim()
    if (!Regex("""\d+(\.\d{0,2})?|\.\d{1,2}""").matches(cleaned)) return null
    return try {
        Money(BigDecimal(cleaned).movePointRight(2).longValueExact())
    } catch (e: ArithmeticException) {
        null
    }
}
