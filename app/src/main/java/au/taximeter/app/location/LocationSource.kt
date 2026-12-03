package au.taximeter.app.location

import android.os.SystemClock
import au.taximeter.fare.trip.LocationFix
import java.time.Instant

/**
 * Where the meter gets its positions and its time. Normally real GPS ([GpsLocationSource]) and the
 * phone's clock; debug builds can swap in a test route played back from a KML file.
 */
interface LocationSource {
    /** The clock that fix times and the meter's own times come from. */
    val clock: MeterClock

    /** True if the user has granted precise (fine) location. */
    fun hasPermission(): Boolean

    /** True if location (GPS) is switched on in the phone's settings. */
    fun isGpsEnabled(): Boolean

    /**
     * Starts updates. [onFix] gets each new fix and [onGpsEnabledChanged] is told when the user
     * turns location off or on. Callbacks arrive on the main thread.
     */
    fun start(onFix: (LocationFix) -> Unit, onGpsEnabledChanged: (Boolean) -> Unit)

    fun stop()

    /** Called as a new trip starts, before [start]. */
    fun onTripStarted() = Unit
}

/** A monotonic clock for metering ([elapsedMillis]) and the wall-clock time that goes with it. */
interface MeterClock {
    /** Milliseconds on a clock that never jumps, the same one [LocationFix.elapsedMillis] uses. */
    fun elapsedMillis(): Long

    /** The date and time now, used to pick day, night or peak rates and for the trip record. */
    fun instant(): Instant
}

/** The phone's own clocks. */
object SystemMeterClock : MeterClock {
    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
    override fun instant(): Instant = Instant.now()
}
