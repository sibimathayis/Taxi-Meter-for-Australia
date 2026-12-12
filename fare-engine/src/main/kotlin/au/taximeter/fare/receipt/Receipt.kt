package au.taximeter.fare.receipt

import au.taximeter.fare.Money
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Who the receipt is from, as the driver typed it in. All optional; blank lines are left out.
 * With an ABN the receipt is headed "Tax invoice" and shows the GST included.
 */
data class ReceiptDetails(
    val businessName: String = "",
    val abn: String = "",
    /** Taxi number plate or licence number. */
    val vehicle: String = "",
    val driver: String = "",
) {
    val hasAbn: Boolean get() = abn.isNotBlank()
}

/** A plain-text receipt for a finished trip, to share by email, SMS or any other app (KAN-29). */
data class Receipt(val subject: String, val text: String) {
    companion object {
        private val dateFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

        /** Builds the receipt for [trip], with times shown in [zone]. */
        fun of(trip: TripRecord, details: ReceiptDetails = ReceiptDetails(), zone: ZoneId): Receipt {
            val start = trip.startInstant.atZone(zone)
            val end = trip.endInstant.atZone(zone)
            val title = if (details.hasAbn) "Tax invoice" else "Taxi receipt"
            val date = start.format(dateFormat)
            val text = buildString {
                appendLine(title)
                details.businessName.ifNotBlank { appendLine(it) }
                details.abn.ifNotBlank { appendLine("ABN $it") }
                details.vehicle.ifNotBlank { appendLine("Taxi $it") }
                details.driver.ifNotBlank { appendLine("Driver $it") }
                appendLine()
                appendLine("Date: $date")
                appendLine("Time: ${start.format(timeFormat).lowercase()} to ${end.format(timeFormat).lowercase()}")
                appendLine("Fare area: ${trip.region}")
                appendLine("Tariff: ${trip.tariff}")
                appendLine("Distance: ${String.format(Locale.ROOT, "%.2f km", trip.distanceKm)}")
                appendLine()
                trip.fixedFareLines.forEach { appendLine(line(it)) }
                trip.meteredLines.forEach { appendLine(line(it)) }
                trip.levyLines.forEach { appendLine(line(it)) }
                trip.extraLines.forEach { appendLine(line(it)) }
                appendLine("-".repeat(WIDTH))
                appendLine(row("Total", trip.total))
                if (details.hasAbn) appendLine("Total includes GST of ${gstIncluded(trip.total)}")
                appendLine()
                append("Receipt no. ${trip.id}")
            }
            return Receipt(subject = "$title, $date, ${trip.total}", text = text)
        }

        /** The GST in a GST-inclusive [total]: one eleventh, rounded to the cent. */
        fun gstIncluded(total: Money): Money = Money(Math.round(total.cents / 11.0))

        private const val WIDTH = 32

        private fun line(l: RecordLine) = row(if (l.detail != null) "${l.label} (${l.detail})" else l.label, l.amount)

        private fun row(label: String, amount: Money): String {
            val value = amount.toString()
            val gap = (WIDTH - label.length - value.length).coerceAtLeast(1)
            return label + " ".repeat(gap) + value
        }

        private inline fun String.ifNotBlank(block: (String) -> Unit) {
            if (isNotBlank()) block(trim())
        }
    }
}
