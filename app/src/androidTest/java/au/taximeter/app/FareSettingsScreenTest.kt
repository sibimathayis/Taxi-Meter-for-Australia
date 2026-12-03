package au.taximeter.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import au.taximeter.app.rates.FareSettingsScreen
import au.taximeter.app.rates.FareSettingsState
import au.taximeter.fare.tariff.EditableAmount
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Instrumented test, run on a device or emulator with `./gradlew connectedAndroidTest`. */
@RunWith(AndroidJUnit4::class)
class FareSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val flagfall = EditableAmount("areas.urban.hiringCharge", "Urban", "Flagfall", "5.17")

    @Test
    fun editingAnAmountOffersSaveOnlyWhenValid() {
        var state by mutableStateOf(FareSettingsState(amounts = listOf(flagfall), source = "test"))
        composeRule.setContent {
            FareSettingsScreen(
                state = state,
                onEdit = { key, value -> state = state.copy(edits = state.edits + (key to value)) },
                onSave = {}, onDiscard = {}, onReset = {}, onImport = {}, onExport = {},
                onDismissMessage = {}, onClose = {},
            )
        }
        composeRule.onNodeWithText("Urban").assertExists()
        composeRule.onNodeWithTag("reset").assertIsNotEnabled()

        val field = composeRule.onNodeWithTag("amount:${flagfall.key}")
        field.performTextClearance()
        field.performTextInput("5.50")
        composeRule.onNodeWithTag("save").assertIsEnabled()

        field.performTextClearance()
        field.performTextInput("abc")
        composeRule.onNodeWithTag("save").assertIsNotEnabled()
        composeRule.onNodeWithText("Enter an amount such as 2.61").assertExists()
    }
}
