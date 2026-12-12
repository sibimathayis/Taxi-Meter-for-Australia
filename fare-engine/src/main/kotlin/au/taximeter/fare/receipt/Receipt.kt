package au.taximeter.fare.receipt

import au.taximeter.fare.Money
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A plain-text record of a finished trip, to share by email, SMS or any other app (KAN-29): the fare
 * this app calculated and, from the passenger's notes (KAN-34), the taxi and what the driver charged.
 */
data class Receipt(val subject: String, val text: String) {
    companion object {
        private val dateFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

        /** Builds the record for [trip], with times shown in [zone]. */
        fun of(trip: TripRecord, notes: PassengerNotes = PassengerNotes(), zone: ZoneId): Receipt {
            val start = trip.startInstant.atZone(zone)
            val end = trip.endInstant.atZone(zone)
            val title = "Taxi trip record"
            val date = start.format(dateFormat)
            val text = buildString {
                appendLine(title)
                notes.taxiPlate.ifNotBlank { appendLine("Taxi $it") }
                notes.company.ifNotBlank { appendLine("Company $it") }
                notes.driver.ifNotBlank { appendLine("Driver $it") }
                appendLine()
                appendLine("Date: $date")
                appendLine("Time: ${start.format(timeFormat).lowercase()} to ${end.format(timeFormat).lowercase()}")
                appendLine("Fare area: ${trip.region}")
                appendLine("Tariff: ${trip.tariff}")
                appendLine("Distance: ${String.format(Locale.ROOT, "%.2f km", trip.distanceKm)}")
                appendLine()
                appendLine("Fare calculated by Taxi Meter")
                trip.fixedFareLines.forEach { appendLine(line(it)) }
                trip.meteredLines.forEach { appendLine(line(it)) }
                trip.levyLines.forEach { appendLine(line(it)) }
                trip.extraLines.forEach { appendLine(line(it)) }
                appendLine("-".repeat(WIDTH))
                appendLine(row("Total", trip.total))
                notes.charged?.let { charged ->
                    appendLine(row("Charged by driver", charged))
                    appendLine(differenceText(charged, trip.total))
                }
                appendLine()
                append("Trip no. ${trip.id}")
            }
            val subject = notes.charged?.let { "$title, $date, charged $it, calculated ${trip.total}" }
                ?: "$title, $date, ${trip.total}"
            return Receipt(subject = subject, text = text)
        }

        /** For example `Charged $5.65 more than calculated`. */
        fun differenceText(charged: Money, calculated: Money): String {
            val diff = charged.cents - calculated.cents
            return when {
                diff > 0 -> "Charged ${Money(diff)} more than calculated"
                diff < 0 -> "Charged ${Money(-diff)} less than calculated"
                else -> "Charged the calculated fare"
            }
        }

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
