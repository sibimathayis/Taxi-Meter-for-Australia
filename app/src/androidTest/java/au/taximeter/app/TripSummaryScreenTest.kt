package au.taximeter.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import au.taximeter.app.meter.TripSummaryScreen
import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.trip.CompletedTrip
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** Instrumented test, run on a device or emulator with `./gradlew connectedAndroidTest`. */
@RunWith(AndroidJUnit4::class)
class TripSummaryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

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

    @Test
    fun addingATollIncreasesTheTotal() {
        var summary by mutableStateOf(TripSummary(trip))
        composeRule.setContent {
            TripSummaryScreen(
                summary = summary,
                onAddExtra = { kind, amount, note -> summary = summary.withExtra(Extra(kind, amount, note)) },
                onRemoveExtra = { summary = summary.withoutExtra(it) },
                onNewTrip = {},
            )
        }
        composeRule.onNodeWithTag("levy0").assertTextEquals("$1.32")
        composeRule.onNodeWithTag("total").assertTextEquals("$34.85")

        composeRule.onNodeWithTag("extraAmount").performTextInput("10.07")
        composeRule.onNodeWithText("Add extra").performClick()
        composeRule.onNodeWithTag("total").assertTextEquals("$44.92")

        composeRule.onNodeWithText("Remove").performClick()
        composeRule.onNodeWithTag("total").assertTextEquals("$34.85")
    }
}
