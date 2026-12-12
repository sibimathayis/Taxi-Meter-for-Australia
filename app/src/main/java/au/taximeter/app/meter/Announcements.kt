package au.taximeter.app.meter

import au.taximeter.fare.Money
import au.taximeter.fare.trip.TripState

/**
 * What the meter says out loud when the screen moves from [before] to [after] (KAN-19):
 * - Start: "Trip started."
 * - Stop: "Trip ended." then "Calculating tolls." while the toll lookup runs.
 * - Lookup done: the toll total, or "No toll charges."
 * - Once the tolls are settled (added, skipped or none): the total fare.
 * Several can happen in one step (Stop ends the trip and starts the toll lookup together), so they
 * come back in the order they should be spoken.
 */
fun announcementsFor(before: MeterUiState, after: MeterUiState): List<String> = buildList {
    if (before.reading.state == TripState.READY && after.reading.state == TripState.RUNNING) {
        add("Trip started.")
    }
    if (before.summary == null && after.summary != null) {
        add("Trip ended.")
        // Without automatic tolls there is nothing more to wait for, so the fare is final now.
        if (after.tollStatus == TollStatus.Off) add(totalFare(after))
    }
    if (before.summary != null && before.tollStatus != after.tollStatus) {
        addAll(tollAnnouncements(before.tollStatus, after))
    } else if (before.summary == null && after.tollStatus == TollStatus.Checking) {
        add("Calculating tolls.")
    }
}

private fun tollAnnouncements(before: TollStatus, after: MeterUiState): List<String> = when (val status = after.tollStatus) {
    TollStatus.Checking -> listOf("Calculating tolls.")
    // Tolls found: say the total while the driver reviews them; the fare follows once they're added.
    is TollStatus.Review -> listOf("Total tolls ${spokenMoney(status.total)}.")
    is TollStatus.Added, TollStatus.Skipped -> listOf(totalFare(after))
    TollStatus.NoTolls -> listOf("No toll charges.", totalFare(after))
    is TollStatus.Failed -> listOf("Couldn't calculate tolls. Please add any tolls by hand.")
    TollStatus.Off -> emptyList()
}

private fun totalFare(state: MeterUiState): String =
    "Total fare ${spokenMoney(state.summary?.total ?: Money.ZERO)}."

/** Money as it should be read aloud, for example "12 dollars and 30 cents" rather than "$12.30". */
fun spokenMoney(amount: Money): String {
    val dollars = amount.cents / 100
    val cents = amount.cents % 100
    val dollarPart = if (dollars == 1L) "1 dollar" else "$dollars dollars"
    return when {
        cents == 0L -> dollarPart
        dollars == 0L -> if (cents == 1L) "1 cent" else "$cents cents"
        else -> "$dollarPart and " + (if (cents == 1L) "1 cent" else "$cents cents")
    }
}
