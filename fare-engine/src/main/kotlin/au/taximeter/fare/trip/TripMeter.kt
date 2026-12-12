package au.taximeter.fare.trip

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.FareMeter
import au.taximeter.fare.Money
import au.taximeter.fare.route.Leg
import au.taximeter.fare.route.TrackPoint
import au.taximeter.fare.tariff.PublicHolidayCalendar
import au.taximeter.fare.tariff.StateTariff
import au.taximeter.fare.toll.RoutePoint
import au.taximeter.fare.toMoney
import java.time.Instant
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One position reading from the phone's GPS. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    /** Estimated horizontal accuracy, in metres (68% confidence, as Android reports it). */
    val accuracyMetres: Double,
    /** When the fix was taken, on the same monotonic clock passed to [TripMeter]'s other calls. */
    val elapsedMillis: Long,
)

enum class TripState { READY, RUNNING, PAUSED, STOPPED }

/** What the meter screen shows at a moment in time. */
data class MeterReading(
    val state: TripState,
    /** The fare so far, or null before the trip starts. */
    val fare: Fare?,
    val distanceKm: Double,
    /** Time the meter has been running, not counting pauses. */
    val elapsedMillis: Long,
    /** Accuracy of the last usable GPS fix, or null if there has not been one this trip. */
    val gpsAccuracyMetres: Double?,
    /**
     * True while running with no usable fix for longer than the meter's gap time, for example in a
     * tunnel. The distance is filled in when the signal comes back.
     */
    val gpsLost: Boolean = false,
    /** Government levies charged on every trip, such as the NSW levy. Not part of [fare]. */
    val levies: List<Charge> = emptyList(),
) {
    /**
     * What the passenger owes so far: the metered fare plus the levies, or null before the trip
     * starts. This is the amount shown on the meter screen; the trip summary lists the levies as
     * their own lines and its total starts from the same amount.
     */
    val total: Money? get() = fare?.let { f -> levies.fold(f.total) { sum, levy -> sum + levy.amount } }
}

/**
 * A finished trip, handed to the trip summary (KAN-8). It holds the metered fare and the state's
 * fixed levies; extras such as tolls and booking fees are added by the summary.
 */
data class CompletedTrip(
    val startedAt: Instant,
    val endedAt: Instant,
    val areaName: String,
    val fare: Fare,
    val distanceKm: Double,
    val chargedDistanceKm: Double,
    val waitingSeconds: Double,
    /** Time the meter was running, not counting pauses. */
    val meteredMillis: Long,
    /** GPS positions used while the meter was running, in order. Used to look up tolls. */
    val route: List<RoutePoint> = emptyList(),
    /**
     * The same positions with the time each was taken (KAN-35) and how the way to each was charged:
     * by distance or as waiting time (KAN-36).
     */
    val track: List<TrackPoint> = emptyList(),
    /** The waiting time rate charged on this trip, in cents per minute, for the route map's pins. */
    val waitingCentsPerMinute: Double = 0.0,
    /** Government levies charged on every trip, such as the NSW levy. Not part of [fare]. */
    val levies: List<Charge> = emptyList(),
    /** Times GPS was lost while moving (tunnels) and the distance was filled in afterwards. */
    val gpsGaps: Int = 0,
    /** Distance filled in across those gaps, in kilometres (straight line), part of [distanceKm]. */
    val gapDistanceKm: Double = 0.0,
)

/**
 * Runs one trip from Start to Stop, turning GPS fixes into movement for a [FareMeter].
 *
 * Times passed in as `nowMillis` and [LocationFix.elapsedMillis] must come from one monotonic
 * clock (on Android, `SystemClock.elapsedRealtime()` and `Location.elapsedRealtimeNanos`), so a
 * change to the phone's wall clock can't change the fare. Wall-clock [Instant]s are only used to
 * pick the tariff (day, night, peak) and for the record of the trip.
 *
 * While running, every millisecond between Start (or Resume) and Pause (or Stop) is charged:
 * either as part of a movement between two GPS fixes, or as waiting time when no position is
 * known, such as before the first fix. Paused time is not charged.
 *
 * Fixes are filtered before they reach the fare:
 * - fixes less accurate than [maxAccuracyMetres] are skipped, and the next good fix covers the gap;
 * - a jump faster than [maxSpeedKmh] is treated as a GPS glitch and skipped the same way;
 * - movement shorter than [minMoveMetres] is treated as GPS drift while standing still, and charged
 *   as waiting time with no distance.
 *
 * When no usable fix arrives for [gapMillis] or more, for example in a tunnel, the meter treats it
 * as lost GPS rather than slow traffic. When positions come back, the straight-line distance from
 * the last fix before the gap to the first one after it is charged by distance, and only the time
 * that distance can't account for is charged as waiting (see [FareMeter.recordGap]).
 *
 * Not thread safe: call it from one thread.
 */
class TripMeter(
    private val tariff: StateTariff,
    private val areaId: String,
    private val holidays: PublicHolidayCalendar = PublicHolidayCalendar.NONE,
    private val maxAccuracyMetres: Double = 25.0,
    private val maxSpeedKmh: Double = 200.0,
    private val minMoveMetres: Double = 3.0,
    private val gapMillis: Long = 10_000,
) {
    var state: TripState = TripState.READY
        private set

    private var meter: FareMeter? = null
    private var startedAt: Instant? = null
    private var meteredMillis = 0L
    private var runningSince = 0L
    private var lastAccuracy: Double? = null
    private val route = mutableListOf<RoutePoint>()
    private val track = mutableListOf<TrackPoint>()
    private var startMillis = 0L

    /** Where the passenger was picked up: the first GPS position of the trip, once there is one. */
    val pickUp: RoutePoint? get() = route.firstOrNull()
    private var gpsGaps = 0
    private var gapMetres = 0.0

    // The point up to which time has been charged, and where the vehicle was then (if known).
    private var anchorMillis = 0L
    private var anchorFix: LocationFix? = null

    /** Starts the meter. Only allowed once, from [TripState.READY]. */
    fun start(startedAt: Instant, nowMillis: Long) {
        check(state == TripState.READY) { "Trip already started" }
        meter = FareMeter(tariff, areaId, startedAt, holidays)
        this.startedAt = startedAt
        startMillis = nowMillis
        state = TripState.RUNNING
        beginRunning(nowMillis)
    }

    /** Stops charging until [resume]. Movement while paused is not charged. */
    fun pause(nowMillis: Long) {
        check(state == TripState.RUNNING) { "Can only pause a running trip" }
        endRunning(nowMillis)
        state = TripState.PAUSED
    }

    fun resume(nowMillis: Long) {
        check(state == TripState.PAUSED) { "Can only resume a paused trip" }
        state = TripState.RUNNING
        beginRunning(nowMillis)
    }

    /** Ends the trip and returns it for the trip summary. */
    fun stop(endedAt: Instant, nowMillis: Long): CompletedTrip {
        check(state == TripState.RUNNING || state == TripState.PAUSED) { "Trip is not in progress" }
        if (state == TripState.RUNNING) endRunning(nowMillis)
        state = TripState.STOPPED
        val meter = meter!!
        return CompletedTrip(
            startedAt = startedAt!!,
            endedAt = endedAt,
            areaName = meter.area.name,
            fare = meter.fare(),
            distanceKm = meter.distanceKm,
            chargedDistanceKm = meter.chargedDistanceKm,
            waitingSeconds = meter.waitingTimeSeconds,
            meteredMillis = meteredMillis,
            route = route.toList(),
            track = track.toList(),
            waitingCentsPerMinute = meter.waitingPerMinute.movePointRight(2).toDouble(),
            levies = levies(),
            gpsGaps = gpsGaps,
            gapDistanceKm = gapMetres / 1000,
        )
    }

    /**
     * Feeds one GPS fix to the meter. Returns true if the fix was used, false if it was ignored
     * (meter not running, or the fix was filtered out).
     */
    fun onLocation(fix: LocationFix): Boolean {
        if (state != TripState.RUNNING) return false
        if (!fix.accuracyMetres.isFinite() || fix.accuracyMetres > maxAccuracyMetres) return false
        val meter = meter!!
        val previous = anchorFix
        if (previous == null) {
            // First position since Start or Resume: the time until now is waiting time.
            val waited = (fix.elapsedMillis - anchorMillis).coerceAtLeast(0)
            if (waited > 0) {
                meter.recordWaiting(waited / 1000.0)
                anchorMillis = fix.elapsedMillis
            }
            anchorFix = fix
            lastAccuracy = fix.accuracyMetres
            addToRoute(fix, Leg.START, waited)
            return true
        }
        if (fix.elapsedMillis <= anchorMillis) return false // stale or duplicate fix
        val seconds = (fix.elapsedMillis - anchorMillis) / 1000.0
        val metres = distanceMetres(previous, fix)
        if (metres / seconds * 3.6 > maxSpeedKmh) return false
        if (fix.elapsedMillis - anchorMillis >= gapMillis && metres >= minMoveMetres) {
            // GPS was lost (a tunnel): fill in the distance rather than calling it waiting time.
            meter.recordGap(metres, seconds)
            gpsGaps++
            gapMetres += metres
            val drivingMillis = (metres / (tariff.speedThresholdKmh / 3.6) * 1000).toLong()
            addToRoute(fix, Leg.GAP, (fix.elapsedMillis - anchorMillis - drivingMillis).coerceAtLeast(0))
        } else {
            val moved = if (metres < minMoveMetres) 0.0 else metres
            meter.record(moved, seconds)
            // The same test FareMeter.record uses to charge by distance or by time.
            val byDistance = moved / seconds * 3.6 >= tariff.speedThresholdKmh
            if (byDistance) addToRoute(fix, Leg.DISTANCE, 0) else addToRoute(fix, Leg.WAITING, fix.elapsedMillis - anchorMillis)
        }
        anchorMillis = fix.elapsedMillis
        anchorFix = fix
        lastAccuracy = fix.accuracyMetres
        return true
    }

    /** What the meter shows at [nowMillis]. */
    fun reading(nowMillis: Long): MeterReading {
        val meter = meter
        val running = if (state == TripState.RUNNING) (nowMillis - runningSince).coerceAtLeast(0) else 0
        return MeterReading(
            state = state,
            fare = meter?.fare(),
            distanceKm = meter?.distanceKm ?: 0.0,
            elapsedMillis = meteredMillis + running,
            gpsAccuracyMetres = lastAccuracy,
            gpsLost = state == TripState.RUNNING && anchorFix != null && nowMillis - anchorMillis >= gapMillis,
            levies = if (meter != null) levies() else emptyList(),
        )
    }

    private fun addToRoute(fix: LocationFix, leg: Leg, waitingMillis: Long) {
        route.add(RoutePoint(fix.latitude, fix.longitude))
        track.add(TrackPoint(fix.latitude, fix.longitude, (fix.elapsedMillis - startMillis).coerceAtLeast(0), leg, waitingMillis))
    }

    private fun levies() = tariff.levies.map { Charge(it.name, it.amount.toMoney()) }

    private fun beginRunning(nowMillis: Long) {
        runningSince = nowMillis
        anchorMillis = nowMillis
        anchorFix = null // a position from before a pause must not count distance driven while paused
    }

    private fun endRunning(nowMillis: Long) {
        // Time since the last fix is charged as waiting: with no newer position, there is no
        // distance to charge.
        if (nowMillis > anchorMillis) {
            meter!!.recordWaiting((nowMillis - anchorMillis) / 1000.0)
            // Shown on the map as waiting where the taxi last was (KAN-36).
            if (anchorFix != null && track.isNotEmpty()) {
                val last = track.last()
                track[track.size - 1] = last.copy(after = last.after + (nowMillis - anchorMillis))
            }
        }
        meteredMillis += (nowMillis - runningSince).coerceAtLeast(0)
        anchorMillis = nowMillis
        anchorFix = null
    }

    companion object {
        private const val EARTH_RADIUS_METRES = 6_371_008.8

        /** Great-circle (haversine) distance between two fixes, in metres. */
        fun distanceMetres(a: LocationFix, b: LocationFix): Double {
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val dLat = lat2 - lat1
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS_METRES * asin(min(1.0, sqrt(h)))
        }
    }
}
