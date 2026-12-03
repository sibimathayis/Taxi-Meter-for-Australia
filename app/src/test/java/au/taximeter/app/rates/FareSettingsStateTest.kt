package au.taximeter.app.rates

import au.taximeter.fare.tariff.EditableAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FareSettingsStateTest {
    private val flagfall = EditableAmount("areas.urban.hiringCharge", "Urban", "Flagfall", "5.17")
    private val state = FareSettingsState(amounts = listOf(flagfall))

    @Test
    fun showsSavedValueUntilEdited() {
        assertEquals("5.17", state.valueOf(flagfall))
        assertEquals("5.5", state.copy(edits = mapOf(flagfall.key to "5.5")).valueOf(flagfall))
    }

    @Test
    fun typingTheSameAmountIsNotAChange() {
        assertFalse(state.copy(edits = mapOf(flagfall.key to "$5.17")).hasChanges)
        assertTrue(state.copy(edits = mapOf(flagfall.key to "5.50")).hasChanges)
    }

    @Test
    fun marksInvalidAmounts() {
        assertEquals(setOf(flagfall.key), state.copy(edits = mapOf(flagfall.key to "5..1")).invalidKeys)
        assertTrue(state.copy(edits = mapOf(flagfall.key to "5.20")).invalidKeys.isEmpty())
    }
}
