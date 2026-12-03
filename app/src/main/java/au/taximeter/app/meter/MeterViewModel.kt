package au.taximeter.app.meter

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import au.taximeter.app.location.GpsLocationSource
import au.taximeter.fare.Money
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.app.rates.TariffRepository
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripMeter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant

/** Everything the meter screen shows. */
data class MeterUiState(
    val reading: MeterReading,
    val gpsEnabled: Boolean = true,
    /** Set when the driver presses Stop: the fare breakdown and any extras added by hand. */
    val summary: TripSummary? = null,
)

/**
 * Owns the current trip. Lives across screen rotation, and keeps GPS running while the trip is
 * running. Everything here runs on the main thread, including GPS callbacks.
 */
class MeterViewModel(application: Application) : AndroidViewModel(application) {
    private val tariffs = TariffRepository(application, STATE)
    private val gps = GpsLocationSource(application)
    private var trip = newTripMeter()
    private var ticker: Job? = null

    private val _ui = MutableStateFlow(MeterUiState(trip.reading(now()), gps.isGpsEnabled()))
    val ui: StateFlow<MeterUiState> = _ui.asStateFlow()

    /** Starts the meter. The screen must have location permission before calling this. */
    fun start() {
        // Pick up any fare changes made in Fare settings since this trip meter was made.
        trip = newTripMeter()
        trip.start(Instant.now(), now())
        startGpsAndTicker()
    }

    fun pause() {
        trip.pause(now())
        stopGpsAndTicker()
        publish()
    }

    fun resume() {
        trip.resume(now())
        startGpsAndTicker()
    }

    fun stop() {
        val completed = trip.stop(Instant.now(), now())
        stopGpsAndTicker()
        _ui.value = _ui.value.copy(reading = trip.reading(now()), summary = TripSummary(completed))
    }

    /** Adds an extra, such as a toll, to the finished trip. */
    fun addExtra(kind: ExtraKind, amount: Money, note: String = "") {
        val summary = _ui.value.summary ?: return
        _ui.value = _ui.value.copy(summary = summary.withExtra(Extra(kind, amount, note)))
    }

    /** Removes the extra at [index] from the finished trip. */
    fun removeExtra(index: Int) {
        val summary = _ui.value.summary ?: return
        _ui.value = _ui.value.copy(summary = summary.withoutExtra(index))
    }

    /** Clears the finished trip and gets the meter ready for the next hiring. */
    fun newTrip() {
        trip = newTripMeter()
        _ui.value = MeterUiState(trip.reading(now()), gps.isGpsEnabled())
    }

    /** Re-checks whether location is on, for example when the app comes back to the foreground. */
    fun refreshGpsEnabled() {
        _ui.value = _ui.value.copy(gpsEnabled = gps.isGpsEnabled())
    }

    private fun onFix(fix: LocationFix) {
        if (trip.onLocation(fix)) publish()
    }

    private fun startGpsAndTicker() {
        gps.start(::onFix) { enabled -> _ui.value = _ui.value.copy(gpsEnabled = enabled) }
        ticker?.cancel()
        // GPS fixes update the fare; this keeps the clock on screen moving between them.
        ticker = viewModelScope.launch {
            while (isActive) {
                publish()
                delay(TICK_MILLIS)
            }
        }
        refreshGpsEnabled()
    }

    private fun stopGpsAndTicker() {
        gps.stop()
        ticker?.cancel()
        ticker = null
    }

    private fun publish() {
        _ui.value = _ui.value.copy(reading = trip.reading(now()))
    }

    // Rates are read fresh for each trip, so changes in Fare settings apply from the next trip.
    private fun newTripMeter() = TripMeter(tariffs.current(), AREA)

    override fun onCleared() {
        gps.stop()
    }

    private companion object {
        // NSW urban fares only for now. Public holidays are not loaded yet, so holiday rates and
        // the day-before-holiday peak charge don't apply.
        const val STATE = "NSW"
        const val AREA = "urban"
        const val TICK_MILLIS = 250L

        fun now() = SystemClock.elapsedRealtime()
    }
}
