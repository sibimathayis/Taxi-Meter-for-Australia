package au.taximeter.app.meter

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.toll.TollCharge
import au.taximeter.fare.trip.CompletedTrip
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class AnnouncementsTest {
    private fun reading(state: TripState) = MeterReading(state, null, 0.0, 0, null)

    private val trip = CompletedTrip(
        startedAt = Instant.parse("2026-11-30T23:00:00Z"),
        endedAt = Instant.parse("2026-11-30T23:15:00Z"),
        areaName = "Urban",
        fare = Fare(Money(517), emptyList(), Money(2_610), Money(226), "day"),
        distanceKm = 10.0,
        chargedDistanceKm = 10.0,
        waitingSeconds = 120.0,
        meteredMillis = 900_000,
        levies = listOf(Charge("NSW Government levy", Money(132))),
    )

    private val ready = MeterUiState(reading(TripState.READY))
    private val running = MeterUiState(reading(TripState.RUNNING))
    private val checking = MeterUiState(reading(TripState.STOPPED), summary = TripSummary(trip), tollStatus = TollStatus.Checking)

    @Test
    fun startingTheTripIsAnnounced() {
        assertEquals(listOf("Trip started."), announcementsFor(ready, running))
    }

    @Test
    fun resumingAfterPauseIsSilent() {
        assertEquals(emptyList<String>(), announcementsFor(running.copy(reading = reading(TripState.PAUSED)), running))
    }

    @Test
    fun stopAnnouncesTripEndAndTollCalculationWithoutFare() {
        assertEquals(listOf("Trip ended.", "Calculating tolls."), announcementsFor(running, checking))
    }

    @Test
    fun stopWithoutAutomaticTollsGivesFareStraightAway() {
        val stopped = checking.copy(tollStatus = TollStatus.Off)
        assertEquals(listOf("Trip ended.", "Total fare 34 dollars and 85 cents."), announcementsFor(running, stopped))
    }

    @Test
    fun foundTollsAnnounceTollTotalThenFareOnceAdded() {
        val review = checking.copy(
            tollStatus = TollStatus.Review(
                listOf(TollCharge(listOf("Harbour Tunnel"), Money(350)), TollCharge(listOf("M2"), Money(942))),
            ),
        )
        assertEquals(listOf("Total tolls 12 dollars and 92 cents."), announcementsFor(checking, review))

        val withTolls = TripSummary(trip)
            .withExtra(Extra(ExtraKind.TOLL, Money(350), "Harbour Tunnel"))
            .withExtra(Extra(ExtraKind.TOLL, Money(942), "M2"))
        val added = review.copy(summary = withTolls, tollStatus = TollStatus.Added(listOf("Harbour Tunnel", "M2"), 2))
        assertEquals(listOf("Total fare 47 dollars and 77 cents."), announcementsFor(review, added))
    }

    @Test
    fun skippedTollsAnnounceFareWithoutTolls() {
        val review = checking.copy(tollStatus = TollStatus.Review(listOf(TollCharge(listOf("M2"), Money(942)))))
        assertEquals(
            listOf("Total fare 34 dollars and 85 cents."),
            announcementsFor(review, review.copy(tollStatus = TollStatus.Skipped)),
        )
    }

    @Test
    fun noTollsAnnounceNoTollChargesThenFare() {
        assertEquals(
            listOf("No toll charges.", "Total fare 34 dollars and 85 cents."),
            announcementsFor(checking, checking.copy(tollStatus = TollStatus.NoTolls)),
        )
    }

    @Test
    fun failedLookupAsksForTollsByHand() {
        assertEquals(
            listOf("Couldn't calculate tolls. Please add any tolls by hand."),
            announcementsFor(checking, checking.copy(tollStatus = TollStatus.Failed("no signal"))),
        )
    }

    @Test
    fun newTripResetIsSilent() {
        val done = checking.copy(tollStatus = TollStatus.NoTolls)
        assertEquals(emptyList<String>(), announcementsFor(done, ready))
    }

    @Test
    fun moneyIsReadInWords() {
        assertEquals("1 dollar", spokenMoney(Money(100)))
        assertEquals("45 cents", spokenMoney(Money(45)))
        assertEquals("7 dollars and 1 cent", spokenMoney(Money(701)))
        assertEquals("0 dollars", spokenMoney(Money.ZERO))
    }
}
