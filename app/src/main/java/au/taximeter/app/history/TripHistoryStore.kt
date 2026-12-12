package au.taximeter.app.history

import android.content.Context
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.TripHistory
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.route.TripRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Keeps finished trips on the phone (KAN-28), in `files/trips.json`, with receipt photos in
 * `files/receipts/` (KAN-34) and routes in `files/routes/` (KAN-35). Nothing leaves the device
 * unless the passenger shares it.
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

    /** Deletes trip [id], its notes and its receipt photo. */
    @Synchronized
    fun delete(id: Long) {
        val photo = load().notesFor(id).receiptPhoto
        write(load().withoutTrip(id))
        photo?.let { photoFile(it).delete() }
        routeFile(id).delete()
    }

    /** Saves the route of a finished trip (KAN-35), in `files/routes/<trip id>.json`. */
    fun saveRoute(route: TripRoute) {
        routeDir.mkdirs()
        val file = routeFile(route.tripId)
        val tmp = File(routeDir, "${file.name}.tmp")
        tmp.writeText(route.toJson())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    /** The saved route of trip [id], or null if none was saved (such as trips from before KAN-35). */
    fun loadRoute(id: Long): TripRoute? =
        routeFile(id).takeIf { it.exists() }?.let { f -> runCatching { f.readText() }.getOrNull()?.let(TripRoute::fromJson) }

    private val routeDir = File(context.applicationContext.filesDir, "routes")

    private fun routeFile(id: Long) = File(routeDir, "$id.json")

    /** Saves what the passenger recorded about trip [id] (KAN-34). A replaced receipt photo is deleted. */
    @Synchronized
    fun saveNotes(id: Long, notes: PassengerNotes) {
        val oldPhoto = load().notesFor(id).receiptPhoto
        write(load().withNotes(id, notes))
        if (oldPhoto != null && oldPhoto != notes.receiptPhoto) photoFile(oldPhoto).delete()
    }

    /** Changes what the passenger recorded about trip [id], starting from what is saved now. */
    @Synchronized
    fun updateNotes(id: Long, change: (PassengerNotes) -> PassengerNotes) = saveNotes(id, change(load().notesFor(id)))

    /** Where receipt photos are kept: `files/receipts/`. */
    val photoDir: File = File(context.applicationContext.filesDir, "receipts")

    fun photoFile(name: String): File = File(photoDir, name)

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
