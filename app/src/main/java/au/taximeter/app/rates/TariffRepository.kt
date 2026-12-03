package au.taximeter.app.rates

import android.content.Context
import android.util.Log
import au.taximeter.fare.tariff.StateTariff
import au.taximeter.fare.tariff.TariffEditor
import au.taximeter.fare.tariff.TariffLoader
import java.io.File
import java.time.Instant

/**
 * Where the meter gets its fares from. The rates built into the app are used until the driver
 * edits or imports their own; those are saved on the phone and used from the next trip on.
 * Reset goes back to the built-in rates.
 */
class TariffRepository(context: Context, private val state: String = "NSW") {
    private val file = File(context.filesDir, "tariffs/${state.lowercase()}.json")

    /** True when the driver's own rates are in use rather than the built-in ones. */
    val isCustom: Boolean get() = file.exists()

    /** When the driver's own rates were last saved, or null if the built-in rates are in use. */
    val savedAt: Instant? get() = if (file.exists()) Instant.ofEpochMilli(file.lastModified()) else null

    /** The built-in rates file for this state. */
    fun builtInText(): String = TariffLoader.bundledText(state)

    /** The rates file in use now. Falls back to the built-in rates if the saved file is unreadable. */
    fun currentText(): String {
        if (!file.exists()) return builtInText()
        val text = runCatching { file.readText() }.getOrNull()
        if (text == null || TariffEditor.problemWith(text, state) != null) {
            Log.w(TAG, "Saved rates for $state are not valid; using built-in rates")
            return builtInText()
        }
        return text
    }

    /** The tariff in use now. */
    fun current(): StateTariff = TariffLoader.parse(currentText())

    /**
     * Saves [text] as the rates to use from the next trip. Returns null on success, or a message
     * saying what is wrong, in which case nothing is saved.
     */
    fun save(text: String): String? {
        TariffEditor.problemWith(text, state)?.let { return it }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            return "Could not save the rates on this phone"
        }
        return null
    }

    /** Goes back to the rates built into the app. */
    fun resetToBuiltIn() {
        file.delete()
    }

    private companion object {
        const val TAG = "TariffRepository"
    }
}
