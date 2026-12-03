package au.taximeter.app

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Instrumented test, run on a device or emulator with `./gradlew connectedAndroidTest`. */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesReadyToStart() {
        composeRule.onNodeWithText("Taxi Meter").assertExists()
        composeRule.onNodeWithTag("status").assertTextEquals("Ready")
        composeRule.onNodeWithTag("fare").assertTextEquals("$0.00")
        composeRule.onNodeWithText("Start").assertExists()
        composeRule.onNodeWithTag("version").assertTextEquals(
            au.taximeter.app.meter.formatVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.GIT_COMMIT),
        )
    }
}
