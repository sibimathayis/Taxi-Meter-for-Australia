package au.taximeter.app.history

import android.content.Context
import au.taximeter.fare.history.TripHistory
import au.taximeter.fare.history.TripRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Keeps finished trips on the phone (KAN-28), in `files/trips.json`. Nothing leaves the device.
 * One per app process; reads and writes are small and synchronised, and callers do them off the
 * main thread.
 */
class TripHistoryStore private constructor(context: Context) {
    private val file = File(context.applicationContext.filesDir, "trips.json")
    private val _history = MutableStateFlow<TripHistory?>(null)

    /** The saved trips, or null until [load] has run. */
    val history: StateFlow<TripHistory?> = _history.asStateFlow()

    @Synchronized
    fun load(): TripHistory = _history.value ?: read().also { _history.value = it }

    /** Saves [record], replacing an earlier save of the same trip. */
    @Synchronized
    fun save(record: TripRecord) = write(load().withTrip(record))

    @Synchronized
    fun delete(id: Long) = write(load().withoutTrip(id))

    private fun read(): TripHistory =
        if (file.exists()) TripHistory.fromJson(runCatching { file.readText() }.getOrDefault("")) else TripHistory()

    private fun write(history: TripHistory) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(history.toJson())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        _history.value = history
    }

    companion object {
        @Volatile private var instance: TripHistoryStore? = null

        fun get(context: Context): TripHistoryStore =
            instance ?: synchronized(this) { instance ?: TripHistoryStore(context).also { instance = it } }
    }
}
