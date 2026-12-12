package au.taximeter.fare.report

import au.taximeter.fare.Money
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.route.TripRoute
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** Problems the passenger can tick when making a report, matching the fare offences regulators list. */
enum class ReportIssue(val label: String) {
    NO_METER("The driver didn't use the meter"),
    SET_FARE("The driver asked for a set price instead of using the meter"),
    MORE_THAN_METER("The driver charged more than the taxi's meter showed"),
    CARD_SURCHARGE("The card payment surcharge seemed too high"),
    LONG_ROUTE("The driver took a longer route than needed"),
}

/** How the charged fare compares with the app's (KAN-37). */
enum class Verdict { OVERCHARGED, AS_EXPECTED, UNDERCHARGED, NOT_ENTERED }

/** The charged fare against the calculated one, allowing for the usual difference between GPS and a taxi meter. */
data class FareCheck(val calculated: Money, val charged: Money?) {
    /** Differences up to this are expected: the larger of $1.00 and 5% of the calculated fare. */
    val tolerance: Money get() = Money(max(MIN_TOLERANCE_CENTS, (calculated.cents * TOLERANCE_PERCENT / 100.0).roundToLong()))

    val difference: Money? get() = charged?.let { Money(it.cents - calculated.cents) }

    /** The difference as a whole percentage of the calculated fare, or null. */
    val percent: Long? get() = difference?.takeIf { calculated.cents > 0 }?.let { (it.cents * 100.0 / calculated.cents).roundToLong() }

    val verdict: Verdict
        get() {
            val diff = difference ?: return Verdict.NOT_ENTERED
            return when {
                diff.cents > tolerance.cents -> Verdict.OVERCHARGED
                diff.cents < -tolerance.cents -> Verdict.UNDERCHARGED
                else -> Verdict.AS_EXPECTED
            }
        }

    /** One sentence for the top of the report. */
    fun headline(): String {
        val charged = charged ?: return "The app calculated $calculated for this trip. The fare charged wasn't entered."
        val diff = difference!!
        val pct = percent?.let { " (${abs(it)}%)" } ?: ""
        return when (verdict) {
            Verdict.OVERCHARGED -> "Charged $charged, which is ${Money(diff.cents)}$pct more than the $calculated this app calculated."
            Verdict.UNDERCHARGED -> "Charged $charged, which is ${Money(-diff.cents)}$pct less than the $calculated this app calculated."
            Verdict.AS_EXPECTED -> "Charged $charged. This app calculated $calculated, which is within the usual difference between GPS and a taxi meter."
            Verdict.NOT_ENTERED -> error("unreachable")
        }
    }

    companion object {
        const val MIN_TOLERANCE_CENTS = 100L
        const val TOLERANCE_PERCENT = 5
    }
}

/** One part of a report, in order. The app draws these on PDF pages; [FareReport.toText] writes them as text. */
sealed interface ReportBlock {
    data class Title(val text: String) : ReportBlock
    data class Heading(val text: String) : ReportBlock
    data class Paragraph(val text: String, val emphasis: Boolean = false) : ReportBlock
    data class Row(val label: String, val value: String, val bold: Boolean = false) : ReportBlock
    data class Bullet(val text: String) : ReportBlock

    /** A drawing of the route, with waiting stops marked. */
    data object RouteSketch : ReportBlock

    /** The photo of the driver's receipt, on its own page. */
    data object ReceiptPhoto : ReportBlock
}

/**
 * A report of one trip for a fare complaint (KAN-37): what was charged against what this app
 * calculated, the trip and taxi details a regulator asks for, the route, and how to lodge the
 * complaint in the trip's state.
 */
data class FareReport(val subject: String, val blocks: List<ReportBlock>, val check: FareCheck, val channel: ComplaintChannel) {
    fun toText(): String = blocks.joinToString("\n") { b ->
        when (b) {
            is ReportBlock.Title -> b.text.uppercase()
            is ReportBlock.Heading -> "\n" + b.text
            is ReportBlock.Paragraph -> b.text
            is ReportBlock.Row -> "${b.label}: ${b.value}"
            is ReportBlock.Bullet -> "- ${b.text}"
            ReportBlock.RouteSketch -> "[Route map]"
            ReportBlock.ReceiptPhoto -> "[Photo of the driver's receipt]"
        }
    }

    companion object {
        private val dateFormat = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        private val stampFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

        /** The state of a trip's fare area label, for example `NSW` from `NSW · Urban`. */
        fun stateOf(trip: TripRecord): String = trip.region.substringBefore("·").trim()

        fun build(
            trip: TripRecord,
            notes: PassengerNotes,
            route: TripRoute?,
            zone: ZoneId,
            generatedAt: Instant,
            pickUpAddress: String? = null,
            dropOffAddress: String? = null,
            issues: Set<ReportIssue> = emptySet(),
            description: String = "",
            hasPhoto: Boolean = notes.receiptPhoto != null,
        ): FareReport {
            val check = FareCheck(trip.total, notes.charged)
            val channel = ComplaintChannels.forState(stateOf(trip))
            val start = trip.startInstant.atZone(zone)
            val end = trip.endInstant.atZone(zone)
            fun time(i: Instant) = i.atZone(zone).format(timeFormat).lowercase()
            val blocks = mutableListOf<ReportBlock>()
            fun row(label: String, value: String?, bold: Boolean = false) {
                if (!value.isNullOrBlank()) blocks += ReportBlock.Row(label, value, bold)
            }

            blocks += ReportBlock.Title("Taxi fare report")
            blocks += ReportBlock.Paragraph(
                "Prepared by the passenger with the Taxi Meter for Australia app, which measured this trip with the phone's GPS " +
                    "and worked out the fare from the regulated rates. Generated ${generatedAt.atZone(zone).format(stampFormat).replace("AM", "am").replace("PM", "pm")}.",
            )
            blocks += ReportBlock.Paragraph(check.headline(), emphasis = check.verdict == Verdict.OVERCHARGED)

            blocks += ReportBlock.Heading("Fare")
            row("Fare charged by the driver", notes.charged?.toString() ?: "Not entered", bold = true)
            row("Fare calculated by this app", trip.total.toString(), bold = true)
            check.difference?.let { d ->
                row("Difference", (if (d.cents > 0) "+" else "") + d.toString() + (check.percent?.let { " ($it%)" } ?: ""))
            }

            blocks += ReportBlock.Heading("Trip")
            row("Date", start.format(dateFormat))
            row("Pick-up time", time(trip.startInstant))
            row("Drop-off time", time(trip.endInstant))
            row("Pick-up", place(pickUpAddress, route?.start?.let { it.lat to it.lon }))
            row("Destination", place(dropOffAddress, route?.end?.let { it.lat to it.lon }))
            row("Distance", String.format(Locale.ROOT, "%.2f km", trip.distanceKm))
            row("Time on the meter", minutes(trip.meteredMillis))
            route?.takeIf { it.waitingMillis > 0 }?.let { row("Charged as waiting time", minutes(it.waitingMillis)) }
            row("Fare area", trip.region)
            row("Tariff", trip.tariff)

            blocks += ReportBlock.Heading("Taxi")
            row("Number plate", notes.taxiPlate.ifBlank { "Not entered" })
            row("Company", notes.company.ifBlank { "Not entered" })
            row("Driver", notes.driver.ifBlank { "Not entered" })
            row("Receipt", if (hasPhoto) "Photo attached (last page)" else "No photo")

            if (issues.isNotEmpty() || description.isNotBlank()) {
                blocks += ReportBlock.Heading("What happened")
                issues.sortedBy { it.ordinal }.forEach { blocks += ReportBlock.Bullet(it.label) }
                if (description.isNotBlank()) blocks += ReportBlock.Paragraph(description.trim())
            }

            blocks += ReportBlock.Heading("Fare calculated by this app")
            (trip.fixedFareLines + trip.meteredLines + trip.levyLines + trip.extraLines).forEach { row(label(it), it.amount.toString()) }
            row("Total", trip.total.toString(), bold = true)

            if (route != null && route.points.size >= 2) {
                blocks += ReportBlock.Heading("Route")
                blocks += ReportBlock.RouteSketch
                val stops = route.waitingPeriods()
                if (stops.isNotEmpty()) {
                    blocks += ReportBlock.Paragraph("Where waiting time was charged (stopped or below the speed threshold):")
                    stops.take(MAX_STOPS).forEach { p ->
                        val cost = p.charge?.let { ", about $it" } ?: ""
                        blocks += ReportBlock.Bullet("${time(route.timeAt(p.startMillis))} for ${minutes(p.millis)}$cost")
                    }
                    if (stops.size > MAX_STOPS) blocks += ReportBlock.Bullet("and ${stops.size - MAX_STOPS} more")
                }
            }

            blocks += ReportBlock.Heading("How to report this")
            blocks += ReportBlock.Paragraph(channel.regulator)
            channel.steps.forEach { blocks += ReportBlock.Bullet(it) }
            channel.phone?.let { row(channel.phoneLabel ?: "Phone", it) }
            channel.email?.let { row("Email", it) }
            channel.url?.let { row("Online", it) }

            blocks += ReportBlock.Heading("About this calculation")
            blocks += ReportBlock.Paragraph(
                "GPS and a taxi meter measure distance a little differently, so a difference of up to ${check.tolerance} " +
                    "(the larger of \$1.00 and 5%) is expected. Tolls, airport fees and other extras are included as recorded in the app. " +
                    "Trip no. ${trip.id}.",
            )
            if (hasPhoto) blocks += ReportBlock.ReceiptPhoto

            val date = start.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
            val subject = "Taxi fare report, $date, " + (notes.charged?.let { "charged $it, calculated ${trip.total}" } ?: "calculated ${trip.total}")
            return FareReport(subject, blocks, check, channel)
        }

        private const val MAX_STOPS = 12

        private fun label(l: RecordLine) = if (l.detail != null) "${l.label} (${l.detail})" else l.label

        private fun place(address: String?, coords: Pair<Double, Double>?): String? {
            val c = coords?.let { String.format(Locale.ROOT, "%.5f, %.5f", it.first, it.second) }
            return when {
                !address.isNullOrBlank() && c != null -> "$address ($c)"
                !address.isNullOrBlank() -> address
                else -> c
            }
        }

        /** For example `12 min 30 s`. */
        fun minutes(millis: Long): String {
            val total = (millis + 500) / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return when {
                h > 0 -> "$h h $m min"
                m > 0 -> if (s > 0) "$m min $s s" else "$m min"
                else -> "$s s"
            }
        }
    }
}
