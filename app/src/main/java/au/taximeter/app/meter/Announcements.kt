package au.taximeter.app.meter

import au.taximeter.fare.Money
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.trip.TripState

/**
 * What the meter says out loud when the screen moves from [before] to [after]: trip start, trip end,
 * tolls being calculated and the toll total. Several can happen in one step (Stop ends the trip and
 * starts the toll lookup together), so they come back in the order they should be spoken.
 */
fun announcementsFor(before: MeterUiState, after: MeterUiState): List<String> = buildList {
    if (before.reading.state == TripState.READY && after.reading.state == TripState.RUNNING) {
        add("Trip started.")
    }
    if (before.summary == null && after.summary != null) {
        add("Trip ended. The fare is ${spokenMoney(after.summary.total)}.")
    }
    if (before.tollStatus != after.tollStatus) {
        tollAnnouncement(before.tollStatus, after)?.let(::add)
    }
}

private fun tollAnnouncement(before: TollStatus, after: MeterUiState): String? = when (val status = after.tollStatus) {
    TollStatus.Checking -> "Calculating tolls."
    // Only speak when the lookup itself finished, not when the screen is reset for a new trip.
    is TollStatus.Added -> if (before != TollStatus.Checking) null else {
        val total = after.summary?.extras.orEmpty()
            .filter { it.kind == ExtraKind.TOLL }
            .fold(Money.ZERO) { sum, e -> sum + e.amount }
        "Tolls calculated. Total tolls ${spokenMoney(total)}."
    }
    TollStatus.NoTolls -> if (before != TollStatus.Checking) null else "Tolls calculated. No tolls on this trip."
    is TollStatus.Failed -> if (before != TollStatus.Checking) null else "Couldn't calculate tolls. Please add any tolls by hand."
    TollStatus.Off -> null
}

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
