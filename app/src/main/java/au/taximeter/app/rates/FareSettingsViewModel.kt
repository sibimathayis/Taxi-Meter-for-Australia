package au.taximeter.app.rates

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import au.taximeter.fare.tariff.EditableAmount
import au.taximeter.fare.tariff.TariffEditor
import au.taximeter.fare.tariff.TariffLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/** Everything the Fare settings screen shows. */
data class FareSettingsState(
    /** Amounts as saved, in file order. */
    val amounts: List<EditableAmount> = emptyList(),
    /** What the driver has typed but not saved yet, keyed by [EditableAmount.key]. */
    val edits: Map<String, String> = emptyMap(),
    /** Where the rates came from, as written in the rates file. */
    val source: String = "",
    val isCustom: Boolean = false,
    val savedAt: Instant? = null,
    /** A result to show once, such as "Rates saved" or what was wrong with an imported file. */
    val message: String? = null,
) {
    fun valueOf(amount: EditableAmount): String = edits[amount.key] ?: amount.value

    /** Keys whose typed value is not a valid amount. */
    val invalidKeys: Set<String> get() = edits.filterValues { TariffEditor.checkAmount(it) == null }.keys

    val hasChanges: Boolean get() = edits.any { (key, value) ->
        amounts.firstOrNull { it.key == key }?.value != TariffEditor.checkAmount(value)
    }
}

/** Lets the driver change fares on the phone, and import or export the rates file. */
class FareSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = TariffRepository(application)
    private val resolver = application.contentResolver

    private val _state = MutableStateFlow(FareSettingsState())
    val state: StateFlow<FareSettingsState> = _state.asStateFlow()

    init {
        reload()
    }

    fun edit(key: String, value: String) {
        _state.value = _state.value.copy(edits = _state.value.edits + (key to value), message = null)
    }

    fun discardEdits() {
        _state.value = _state.value.copy(edits = emptyMap(), message = null)
    }

    fun save() {
        val s = _state.value
        if (s.invalidKeys.isNotEmpty()) {
            _state.value = s.copy(message = "Fix the amounts marked in red first")
            return
        }
        val result = runCatching { TariffEditor.withAmounts(repository.currentText(), s.edits) }
        val problem = result.fold({ repository.save(it) }, { it.message ?: "These rates are not valid" })
        reload(message = problem ?: "Rates saved. They apply from the next trip.")
    }

    fun resetToBuiltIn() {
        repository.resetToBuiltIn()
        reload(message = "Back to the rates built into the app")
    }

    /** Replaces the rates with a file the driver picked. */
    fun import(uri: Uri) {
        val text = runCatching { resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        val problem = if (text == null) "Could not read that file" else repository.save(text)
        if (problem != null) {
            _state.value = _state.value.copy(message = problem)
        } else {
            reload(message = "Rates imported. They apply from the next trip.")
        }
    }

    /** Writes the rates in use to a file the driver picked, so they can be edited or shared. */
    fun export(uri: Uri) {
        val ok = runCatching {
            resolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(repository.currentText()) } != null
        }.getOrDefault(false)
        _state.value = _state.value.copy(message = if (ok) "Rates file saved" else "Could not save the rates file")
    }

    fun messageShown() {
        _state.value = _state.value.copy(message = null)
    }

    private fun reload(message: String? = null) {
        val text = repository.currentText()
        _state.value = FareSettingsState(
            amounts = TariffEditor.amounts(text),
            source = TariffLoader.parse(text).source,
            isCustom = repository.isCustom,
            savedAt = repository.savedAt,
            message = message,
        )
    }
}
