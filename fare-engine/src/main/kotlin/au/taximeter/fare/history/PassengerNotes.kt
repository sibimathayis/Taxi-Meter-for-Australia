package au.taximeter.fare.history

import au.taximeter.fare.Money
import kotlinx.serialization.Serializable

/**
 * What the passenger recorded about a trip (KAN-34): the taxi, what the driver actually charged and a
 * photo of the driver's receipt. These are the details a fare complaint to the Point to Point
 * Commissioner (or another state's regulator) asks for. All optional.
 */
@Serializable
data class PassengerNotes(
    /** The taxi's number plate, for example `T1234`. */
    val taxiPlate: String = "",
    /** The taxi company or network, for example `13cabs`. */
    val company: String = "",
    /** The driver's name or ID, as shown on the taxi's driver display. */
    val driver: String = "",
    /** The total the driver charged, in cents, or null if not entered. */
    val chargedCents: Long? = null,
    /** File name of the receipt photo kept by the app, or null if there is none. */
    val receiptPhoto: String? = null,
) {
    val charged: Money? get() = chargedCents?.let(::Money)

    val hasTaxiDetails: Boolean get() = taxiPlate.isNotBlank() || company.isNotBlank() || driver.isNotBlank()

    val isEmpty: Boolean get() = !hasTaxiDetails && chargedCents == null && receiptPhoto == null

    /** How much more (positive) or less (negative) the driver charged than [calculated], or null if no charge was entered. */
    fun difference(calculated: Money): Money? = chargedCents?.let { Money(it - calculated.cents) }
}
