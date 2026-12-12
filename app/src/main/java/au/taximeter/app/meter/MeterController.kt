package au.taximeter.app.meter

import android.app.Application
import au.taximeter.app.BuildConfig
import au.taximeter.app.dev.DevTools
import au.taximeter.app.location.LocationSource
import au.taximeter.fare.Money
import au.taximeter.fare.fees.AirportFees
import au.taximeter.fare.fees.FixedFare
import au.taximeter.fare.fees.FixedFares
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.route.TripRoute
import au.taximeter.fare.holidays.AustralianPublicHolidays
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.toll.TfnswTollCalculator
import au.taximeter.fare.toll.TollCharge
import au.taximeter.fare.toll.TollCalculator
import au.taximeter.fare.toll.TollLookup
import au.taximeter.fare.trip.CompletedTrip
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.app.rates.FareRegionStore
import au.taximeter.app.rates.TariffRepository
import au.taximeter.app.voice.VoiceAnnouncer
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripMeter
import au.taximeter.fare.trip.TripState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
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
    /** The state and fare area being charged, for example `NSW · Urban` (KAN-27). */
    val regionLabel: String = "",
    /**
     * A fixed fare this trip can be charged (KAN-32): during the trip, the one it gets if it ends in the fare's
     * area, so the meter can show it; after Stop, the one that applies, kept even if the driver switches back to
     * the meter so they can switch again.
     */
    val fixedFare: FixedFare? = null,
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
    /** The state and fare area chosen in Fare settings, read fresh for each trip (KAN-27). */
    private val regions = FareRegionStore(application)
    private var region = regions.region
    /** Real GPS, or in debug builds a test route played back in its place. */
    val location: LocationSource = DevTools.locationSource(application)
    private val gps get() = location
    private var trip = newTripMeter()
    private var ticker: Job? = null
    private var tollJob: Job? = null
    private val tolls: TollCalculator? =
        BuildConfig.TFNSW_API_KEY.takeIf { it.isNotBlank() }?.let { TfnswTollCalculator(it) }

    private val _ui = MutableStateFlow(MeterUiState(trip.reading(now()), gps.isGpsEnabled(), regionLabel = region.label))
    val ui: StateFlow<MeterUiState> = _ui.asStateFlow()

    /** Speaks trip start, trip end and toll progress to the driver (KAN-19). */
    private val voice = VoiceAnnouncer(application)

    /** Airport fees found from where the trip started and ended (KAN-30). */
    private val airportFees: AirportFees by lazy { AirportFees.bundled() }

    /** Fixed fares such as Sydney Airport to the CBD (KAN-32). */
    private val fixedFares: FixedFares by lazy { FixedFares.bundled(airportFees) }

    /** Finished trips kept on the phone (KAN-28). */
    private val history = TripHistoryStore.get(application)

    init {
        scope.launch {
            var before = _ui.value
            _ui.collect { after ->
                announcementsFor(before, after).forEach(voice::say)
                before = after
            }
        }
        // Save each finished trip to the history, and save it again whenever tolls or extras change,
        // so the history always holds what the passenger was charged.
        scope.launch {
            _ui.map { it.summary }.distinctUntilChanged().filterNotNull().collect { summary ->
                val record = TripRecord.from(summary, region.label)
                withContext(Dispatchers.IO) { runCatching { history.save(record) } }
            }
        }
    }

    /** Starts the meter. The screen must have location permission before calling this. */
    fun start() {
        // Pick up any fare changes made in Fare settings since this trip meter was made.
        trip = newTripMeter()
        _ui.value = _ui.value.copy(regionLabel = region.label, fixedFare = null)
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
        saveRoute(completed)
        val fixed = fixedFares.forTrip(region.state, completed.route, completed.startedAt)
        if (fixed != null) {
            // A fixed fare includes tolls, airport fees and levies, so there is nothing to look up (KAN-32).
            _ui.value = _ui.value.copy(
                reading = trip.reading(now()),
                summary = TripSummary(completed).withFixedFare(fixed),
                tollStatus = TollStatus.Off,
                fixedFare = fixed,
            )
            return
        }
        // Trip end and the start of the toll lookup go out as one update, so the voice sees the lookup
        // running and says "Calculating tolls" rather than reading the fare before the tolls are in.
        _ui.value = _ui.value.copy(
            reading = trip.reading(now()),
            summary = meteredSummary(completed),
            tollStatus = if (nswTolls != null) TollStatus.Checking else TollStatus.Off,
            fixedFare = null,
        )
        lookUpTolls(completed)
    }

    /** Keeps the route for the trip's map (KAN-35). */
    private fun saveRoute(completed: CompletedTrip) {
        val route = TripRoute(
            tripId = completed.startedAt.toEpochMilli(),
            startedAt = completed.startedAt.toString(),
            points = completed.track,
            waitingCentsPerMinute = completed.waitingCentsPerMinute,
        )
        scope.launch(Dispatchers.IO) { runCatching { history.saveRoute(route) } }
    }

    /** The metered summary, with airport fees as their own lines straight away (KAN-30); the driver can remove any. */
    private fun meteredSummary(completed: CompletedTrip) =
        TripSummary(completed).withAirportFees(airportFees.forTrip(region.state, completed.route))

    /** Charges the fixed fare, at the maxi-taxi price if [maxiTaxi], in place of the meter (KAN-32). */
    fun useFixedFare(maxiTaxi: Boolean) {
        val fixed = _ui.value.fixedFare ?: return
        val summary = _ui.value.summary ?: return
        tollJob?.cancel()
        _ui.value = _ui.value.copy(summary = summary.withFixedFare(fixed, maxiTaxi), tollStatus = TollStatus.Off)
    }

    /**
     * Charges the meter instead of the fixed fare, for example when the passenger made a stop on the way:
     * the airport fee goes back on and tolls are looked up as for any trip.
     */
    fun useMeteredFare() {
        val summary = _ui.value.summary ?: return
        if (summary.fixedFare == null) return
        val completed = summary.trip
        val extras = summary.extras.fold(meteredSummary(completed)) { s, e -> s.withExtra(e) }
        _ui.value = _ui.value.copy(
            summary = extras,
            tollStatus = if (nswTolls != null) TollStatus.Checking else TollStatus.Off,
        )
        lookUpTolls(completed)
    }

    /**
     * Looks up tolls for the driven route and puts them up for the driver to review. Nothing is added to the
     * total until the driver confirms; after that they can still remove any one, since TfNSW gives estimates.
     */
    private fun lookUpTolls(completed: CompletedTrip) {
        val tolls = nswTolls ?: return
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
        _ui.value = MeterUiState(trip.reading(now()), gps.isGpsEnabled(), regionLabel = region.label)
    }

    /** Re-checks whether location is on, for example when the app comes back to the foreground. */
    fun refreshGpsEnabled() {
        // Between trips, pick up a fare area changed in Fare settings so the meter screen shows it.
        if (trip.state == TripState.READY) {
            trip = newTripMeter()
            _ui.value = _ui.value.copy(reading = trip.reading(now()), regionLabel = region.label)
        }
        _ui.value = _ui.value.copy(gpsEnabled = gps.isGpsEnabled())
    }

    private fun onFix(fix: LocationFix) {
        if (trip.onLocation(fix)) {
            // Once the pick-up point is known, show any fixed fare the trip could get (KAN-32).
            if (_ui.value.fixedFare == null && trip.pickUp != null && trip.state == TripState.RUNNING) {
                val offered = fixedFares.offeredFrom(region.state, trip.pickUp!!, gps.clock.instant())
                if (offered != null) _ui.value = _ui.value.copy(fixedFare = offered)
            }
            publish()
        }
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
    private fun newTripMeter(): TripMeter {
        region = regions.region
        val tariff = TariffRepository(application, region.state).current()
        // A driver's own rates file might not have the chosen area; fall back to its first one.
        val area = region.area.takeIf { it in tariff.areas } ?: tariff.areas.keys.first()
        return TripMeter(tariff, area, AustralianPublicHolidays.forState(region.state))
    }

    /** The automatic toll lookup uses Transport for NSW, so it only runs for NSW trips. */
    private val nswTolls: TollCalculator? get() = tolls.takeIf { region.state == "NSW" }

    companion object {
        @Volatile private var instance: MeterController? = null

        /** The app's one meter. */
        fun get(application: Application): MeterController =
            instance ?: synchronized(this) { instance ?: MeterController(application).also { instance = it } }


        private const val TICK_MILLIS = 250L
        /** Shortest time the "Calculating tolls" dialog shows after Stop. */
        private val MIN_CALCULATING_TOLLS = 5.seconds
    }
}
