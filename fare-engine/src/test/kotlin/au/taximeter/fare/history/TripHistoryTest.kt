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

class PassengerNotesTest {
    private fun record(id: Long) = TripRecord(
        id = id, startedAt = "2026-12-12T09:00:00Z", endedAt = "2026-12-12T09:15:00Z",
        region = "NSW · Urban", tariff = "Urban, day rate", distanceKm = 10.0, meteredMillis = 900_000,
        lines = listOf(RecordLine(LineKind.METERED, "Flagfall", 517)), totalCents = 517,
    )

    @Test
    fun notesSurviveTheTripBeingSavedAgain() {
        val notes = PassengerNotes(taxiPlate = "T1234", chargedCents = 900, receiptPhoto = "1.jpg")
        val history = TripHistory().withTrip(record(1)).withNotes(1, notes).withTrip(record(1).copy(totalCents = 600))
        assertEquals(notes, history.notesFor(1))
        assertEquals(600, history.trips.single().totalCents)
    }

    @Test
    fun notesCanBeSavedBeforeTheTrip() {
        val history = TripHistory().withNotes(5, PassengerNotes(company = "13cabs")).withTrip(record(5))
        assertEquals("13cabs", history.notesFor(5).company)
    }

    @Test
    fun deletingATripDeletesItsNotes() {
        val history = TripHistory().withTrip(record(1)).withNotes(1, PassengerNotes(driver = "Sam")).withoutTrip(1)
        assertTrue(history.notes.isEmpty())
        assertEquals(PassengerNotes(), history.notesFor(1))
    }

    @Test
    fun emptyNotesAreNotKept() {
        val history = TripHistory().withNotes(1, PassengerNotes(driver = "Sam")).withNotes(1, PassengerNotes())
        assertTrue(history.notes.isEmpty())
    }

    @Test
    fun differenceAndJson() {
        val notes = PassengerNotes(chargedCents = 4500)
        assertEquals(Money(565), notes.difference(Money(3935)))
        assertEquals(null, PassengerNotes().difference(Money(3935)))
        val history = TripHistory().withTrip(record(1)).withNotes(1, notes)
        assertEquals(history, TripHistory.fromJson(history.toJson()))
        // A history saved before KAN-34 has no notes and still loads.
        val oldFile = TripHistory(history.trips).toJson().replace(",\"notes\":{}", "")
        assertTrue(!oldFile.contains("notes"))
        assertEquals(1, TripHistory.fromJson(oldFile).trips.size)
    }
}
