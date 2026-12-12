package au.taximeter.app.meter

import android.app.Application
import au.taximeter.app.BuildConfig
import au.taximeter.app.dev.DevTools
import au.taximeter.app.location.LocationSource
import au.taximeter.fare.Money
import au.taximeter.fare.holidays.NswPublicHolidays
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.toll.TfnswTollCalculator
import au.taximeter.fare.toll.TollCharge
import au.taximeter.fare.toll.TollCalculator
import au.taximeter.fare.toll.TollLookup
import au.taximeter.fare.trip.CompletedTrip
import au.taximeter.app.rates.TariffRepository
import au.taximeter.app.voice.VoiceAnnouncer
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Everything the meter screen shows. */
data class MeterUiState(
    val reading: MeterReading,
    val gpsEnabled: Boolean = true,
    /** Set when the driver presses Stop: the fare breakdown and any extras added by hand. */
    val summary: TripSummary? = null,
    /** What the automatic toll lookup is doing for the finished trip, shown on the summary. */
    val tollStatus: TollStatus = TollStatus.Off,
)

/** Progress of the automatic toll lookup for a finished trip. */
sealed interface TollStatus {
    /** No API key, so tolls are added by hand. */
    data object Off : TollStatus
    /** Looking up tolls; a "Calculating tolls" dialog is showing. */
    data object Checking : TollStatus
    /** Tolls found but not yet added: the driver is reviewing them in a dialog. */
    data class Review(val tolls: List<TollCharge>) : TollStatus {
        /** All the tolls together, as shown in the dialog. */
        val total: Money get() = tolls.fold(Money.ZERO) { sum, t -> sum + t.amount }
    }
    /** The driver chose not to add the found tolls, or skipped the lookup. */
    data object Skipped : TollStatus
    data class Added(val roads: List<String>, val count: Int = 1) : TollStatus
    data object NoTolls : TollStatus
    data class Failed(val reason: String) : TollStatus
}

/**
 * Owns the current trip. There is one for the whole app process, so the trip outlives the screen:
 * it keeps running when the app is minimised, the screen turns off or the activity is recreated.
 * While a trip is running or paused, [MeterService] keeps the process in the foreground with a
 * notification so Android does not stop GPS (KAN-25). Everything here runs on the main thread,
 * including GPS callbacks.
 */
class MeterController private constructor(private val application: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tariffs = TariffRepository(application, STATE)
    /** Real GPS, or in debug builds a test route played back in its place. */
    val location: LocationSource = DevTools.locationSource(application)
    private val gps get() = location
    private var trip = newTripMeter()
    private var ticker: Job? = null
    private var tollJob: Job? = null
    private val tolls: TollCalculator? =
        BuildConfig.TFNSW_API_KEY.takeIf { it.isNotBlank() }?.let { TfnswTollCalculator(it) }

    private val _ui = MutableStateFlow(MeterUiState(trip.reading(now()), gps.isGpsEnabled()))
    val ui: StateFlow<MeterUiState> = _ui.asStateFlow()

    /** Speaks trip start, trip end and toll progress to the driver (KAN-19). */
    private val voice = VoiceAnnouncer(application)

    init {
        scope.launch {
            var before = _ui.value
            _ui.collect { after ->
                announcementsFor(before, after).forEach(voice::say)
                before = after
            }
        }
    }

    /** Starts the meter. The screen must have location permission before calling this. */
    fun start() {
        // Pick up any fare changes made in Fare settings since this trip meter was made.
        trip = newTripMeter()
        gps.onTripStarted()
        trip.start(gps.clock.instant(), now())
        startGpsAndTicker()
        MeterService.start(application)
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
        val completed = trip.stop(gps.clock.instant(), now())
        stopGpsAndTicker()
        MeterService.stop(application)
        // Trip end and the start of the toll lookup go out as one update, so the voice sees the lookup
        // running and says "Calculating tolls" rather than reading the fare before the tolls are in.
        _ui.value = _ui.value.copy(
            reading = trip.reading(now()),
            summary = TripSummary(completed),
            tollStatus = if (tolls != null) TollStatus.Checking else TollStatus.Off,
        )
        lookUpTolls(completed)
    }

    /**
     * Looks up tolls for the driven route and puts them up for the driver to review. Nothing is added to the
     * total until the driver confirms; after that they can still remove any one, since TfNSW gives estimates.
     */
    private fun lookUpTolls(completed: CompletedTrip) {
        val tolls = tolls ?: return
        tollJob = scope.launch {
            val shownAt = TimeSource.Monotonic.markNow()
            val result = withContext(Dispatchers.IO) { tolls.lookup(completed.route, completed.startedAt) }
            // Keep "Calculating tolls" up for a minimum time even when the lookup is quick, so the dialog
            // stays on screen while "Trip ended. Calculating tolls." is spoken (KAN-23).
            delay(MIN_CALCULATING_TOLLS - shownAt.elapsedNow())
            val summary = _ui.value.summary
            if (summary?.trip !== completed) return@launch // driver already started a new trip
            _ui.value = when (result) {
                // Shown to the driver first; added only once they confirm (see addReviewedTolls).
                is TollLookup.Found -> _ui.value.copy(tollStatus = TollStatus.Review(result.tolls))
                TollLookup.NoTolls -> _ui.value.copy(tollStatus = TollStatus.NoTolls)
                is TollLookup.Failed -> _ui.value.copy(tollStatus = TollStatus.Failed(result.reason))
            }
        }
    }

    /** Adds the tolls the driver reviewed, one extra per toll, so any single wrong toll can be removed. */
    fun addReviewedTolls() {
        val review = _ui.value.tollStatus as? TollStatus.Review ?: return
        val summary = _ui.value.summary ?: return
        _ui.value = _ui.value.copy(
            summary = review.tolls.fold(summary) { s, toll ->
                s.withExtra(Extra(ExtraKind.TOLL, toll.amount.coerceAtMost(Extra.MAX_EXTRA), toll.name))
            },
            tollStatus = TollStatus.Added(review.tolls.flatMap { it.roads }.distinct(), review.tolls.size),
        )
    }

    /** Leaves the tolls off: skips a lookup still running, or declines the tolls being reviewed. */
    fun skipTolls() {
        val status = _ui.value.tollStatus
        if (status != TollStatus.Checking && status !is TollStatus.Review) return
        tollJob?.cancel()
        _ui.value = _ui.value.copy(tollStatus = TollStatus.Skipped)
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
        tollJob?.cancel()
        trip = newTripMeter()
        MeterService.stop(application)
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
        ticker = scope.launch {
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

    private fun now() = gps.clock.elapsedMillis()

    // Rates are read fresh for each trip, so changes in Fare settings apply from the next trip.
    private fun newTripMeter() = TripMeter(tariffs.current(), AREA, NswPublicHolidays)

    companion object {
        @Volatile private var instance: MeterController? = null

        /** The app's one meter. */
        fun get(application: Application): MeterController =
            instance ?: synchronized(this) { instance ?: MeterController(application).also { instance = it } }


        // NSW urban fares only for now. Night and peak rates come from the trip start time, and
        // NswPublicHolidays supplies the holiday dates for holiday rates and the day-before-holiday
        // peak charge (KAN-26).
        private const val STATE = "NSW"
        private const val AREA = "urban"
        private const val TICK_MILLIS = 250L
        /** Shortest time the "Calculating tolls" dialog shows after Stop. */
        private val MIN_CALCULATING_TOLLS = 5.seconds
    }
}
