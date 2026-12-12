package au.taximeter.fare.history

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.trip.CompletedTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TripHistoryTest {
    private fun trip(start: String) = CompletedTrip(
        startedAt = Instant.parse(start),
        endedAt = Instant.parse(start).plusSeconds(900),
        areaName = "Urban",
        fare = Fare(Money(517), emptyList(), Money(2_610), Money(226), "day"),
        distanceKm = 10.0,
        chargedDistanceKm = 10.0,
        waitingSeconds = 120.0,
        meteredMillis = 900_000,
        levies = listOf(Charge("NSW Government levy", Money(132))),
    )

    private val summary = TripSummary(trip("2026-12-12T09:00:00Z"))
        .withExtra(Extra(ExtraKind.TOLL, Money(450), "Harbour Tunnel"))

    @Test
    fun recordKeepsTheWholeBreakdown() {
        val record = TripRecord.from(summary, "NSW · Urban")
        assertEquals(Instant.parse("2026-12-12T09:00:00Z").toEpochMilli(), record.id)
        assertEquals("Urban, day rate", record.tariff)
        assertEquals(listOf("Flagfall", "Distance", "Waiting time"), record.meteredLines.map { it.label })
        assertEquals("10.00 km", record.meteredLines[1].detail)
        assertEquals(listOf(RecordLine(LineKind.LEVY, "NSW Government levy", 132)), record.levyLines)
        assertEquals(listOf(RecordLine(LineKind.EXTRA, "Toll (Harbour Tunnel)", 450)), record.extraLines)
        // 5.17 + 26.10 + 2.26 + 1.32 + 4.50
        assertEquals(Money(3935), record.total)
        assertEquals(record.total, summary.total)
    }

    @Test
    fun savingTheSameTripAgainReplacesIt() {
        val first = TripRecord.from(TripSummary(trip("2026-12-12T09:00:00Z")), "NSW · Urban")
        val later = TripRecord.from(TripSummary(trip("2026-12-12T11:00:00Z")), "NSW · Urban")
        val history = TripHistory().withTrip(first).withTrip(later).withTrip(TripRecord.from(summary, "NSW · Urban"))
        assertEquals(2, history.trips.size)
        assertEquals(later.id, history.trips.first().id) // newest first
        assertEquals(Money(3935), history.trips[1].total)
        assertEquals(1, history.withoutTrip(later.id).trips.size)
    }

    @Test
    fun roundTripsThroughJson() {
        val history = TripHistory().withTrip(TripRecord.from(summary, "NSW · Urban"))
        assertEquals(history, TripHistory.fromJson(history.toJson()))
    }

    @Test
    fun unreadableFileGivesEmptyHistory() {
        assertTrue(TripHistory.fromJson("not json").trips.isEmpty())
    }

    @Test
    fun keepsAtMostMaxTrips() {
        var history = TripHistory()
        val base = Instant.parse("2026-01-01T00:00:00Z")
        repeat(TripHistory.MAX_TRIPS + 5) { i ->
            history = history.withTrip(TripRecord.from(TripSummary(trip(base.plusSeconds(3600L * i).toString())), "NSW · Urban"))
        }
        assertEquals(TripHistory.MAX_TRIPS, history.trips.size)
        assertEquals(base.plusSeconds(3600L * (TripHistory.MAX_TRIPS + 4)).toEpochMilli(), history.trips.first().id)
    }
}
