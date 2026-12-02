package au.taximeter.fare

import java.math.BigDecimal
import java.math.RoundingMode

/** A named charge on the fare, for example "Peak time hiring charge". */
data class Charge(val name: String, val amount: Money)

/**
 * The metered fare, split into the parts a driver or passenger would see on a receipt.
 * Extras that are not metered (tolls, booking fees, levies) are added later by the trip summary.
 */
data class Fare(
    /** Flagfall. */
    val hiringCharge: Money,
    /** Extra hiring charges that applied at the start of the trip, such as the NSW peak time charge. */
    val extraCharges: List<Charge>,
    val distanceCharge: Money,
    val waitingCharge: Money,
    /** Id of the distance rate used, for example `day`, `night` or `holiday`. */
    val distanceRateId: String,
) {
    val total: Money = extraCharges.fold(hiringCharge + distanceCharge + waitingCharge) { sum, c -> sum + c.amount }
}

/**
 * Converts a dollar amount to [Money]. Fractions of a cent are dropped, because tariff rates are
 * regulated maximums and the meter must never charge above them.
 */
internal fun BigDecimal.toMoney(): Money =
    Money(movePointRight(2).setScale(0, RoundingMode.DOWN).longValueExact())
