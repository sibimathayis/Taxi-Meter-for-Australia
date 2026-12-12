package au.taximeter.fare.history

import au.taximeter.fare.Money
import au.taximeter.fare.summary.SummaryLine
import au.taximeter.fare.summary.TripSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

/** Which part of the fare a line belongs to. */
@Serializable
enum class LineKind { METERED, LEVY, EXTRA, FIXED_FARE }

/** One line of a saved trip's fare, such as "Flagfall $5.17" or "Toll (Harbour Tunnel) $4.50". */
@Serializable
data class RecordLine(val kind: LineKind, val label: String, val cents: Long, val detail: String? = null) {
    val amount: Money get() = Money(cents)
}

/**
 * A finished trip as kept in the trip history (KAN-28): when and where it ran, and the fare
 * breakdown as the passenger was charged, including tolls and other extras. A snapshot: later
 * changes to the rates don't change it. Has no GPS route, so history stays small and private.
 */
@Serializable
data class TripRecord(
    /** Unique per trip: the start time in epoch milliseconds. */
    val id: Long,
    /** ISO-8601 instants, for example `2026-12-12T09:30:00Z`. */
    val startedAt: String,
    val endedAt: String,
    /** The fare area chosen, for example `NSW · Urban`. */
    val region: String,
    /** The tariff the trip was charged at, for example `Urban, night rate`. */
    val tariff: String,
    val distanceKm: Double,
    val meteredMillis: Long,
    val lines: List<RecordLine>,
    val totalCents: Long,
) {
    val total: Money get() = Money(totalCents)
    val startInstant: Instant get() = Instant.parse(startedAt)
    val endInstant: Instant get() = Instant.parse(endedAt)

    val meteredLines: List<RecordLine> get() = lines.filter { it.kind == LineKind.METERED }
    val levyLines: List<RecordLine> get() = lines.filter { it.kind == LineKind.LEVY }
    val extraLines: List<RecordLine> get() = lines.filter { it.kind == LineKind.EXTRA }
    /** The fixed fare charged instead of the meter, if any (KAN-32). */
    val fixedFareLines: List<RecordLine> get() = lines.filter { it.kind == LineKind.FIXED_FARE }

    companion object {
        /** A record of [summary] as it stands now. Saving it again after a change replaces the old one. */
        fun from(summary: TripSummary, region: String): TripRecord {
            val trip = summary.trip
            fun List<SummaryLine>.toRecordLines(kind: LineKind) = map { RecordLine(kind, it.label, it.amount.cents, it.detail) }
            return TripRecord(
                id = trip.startedAt.toEpochMilli(),
                startedAt = trip.startedAt.toString(),
                endedAt = trip.endedAt.toString(),
                region = region,
                tariff = summary.tariff,
                distanceKm = trip.distanceKm,
                meteredMillis = trip.meteredMillis,
                // A fixed fare replaces the metered fare and levies, so only what the passenger was charged is kept.
                lines = (
                    summary.fixedFareLine?.let { listOf(it).toRecordLines(LineKind.FIXED_FARE) }
                        ?: (summary.meteredLines.toRecordLines(LineKind.METERED) + summary.levyLines.toRecordLines(LineKind.LEVY))
                    ) + summary.extraLines.toRecordLines(LineKind.EXTRA),
                totalCents = summary.total.cents,
            )
        }
    }
}

/**
 * The saved trips, newest first, at most [MAX_TRIPS] of them. Immutable; [withTrip] returns a new
 * history. Stored as JSON by the app.
 */
@Serializable
data class TripHistory(val trips: List<TripRecord> = emptyList()) {
    /** Adds [record], or replaces the saved trip with the same id (for example after a toll is added). */
    fun withTrip(record: TripRecord): TripHistory =
        TripHistory((listOf(record) + trips.filter { it.id != record.id }).sortedByDescending { it.id }.take(MAX_TRIPS))

    fun withoutTrip(id: Long): TripHistory = TripHistory(trips.filter { it.id != id })

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Oldest trips are dropped past this, so the file stays small. About a month of full-time work. */
        const val MAX_TRIPS = 1000

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Reads a saved history. An unreadable file gives an empty history rather than crashing the meter. */
        fun fromJson(text: String): TripHistory =
            runCatching { json.decodeFromString(serializer(), text) }.getOrDefault(TripHistory())
    }
}
