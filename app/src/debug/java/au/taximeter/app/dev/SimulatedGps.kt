package au.taximeter.app.dev

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import au.taximeter.app.location.GpsLocationSource
import au.taximeter.app.location.LocationSource
import au.taximeter.app.location.MeterClock
import au.taximeter.fare.replay.KmlRoute
import au.taximeter.fare.replay.RouteReplay
import au.taximeter.fare.trip.LocationFix
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

/** What the test route panel shows. */
data class SimState(
    val route: KmlRoute? = null,
    val lengthMetres: Double = 0.0,
    val durationMillis: Long = 0,
    /** How far into the route the car is, in route time. */
    val progressMillis: Long = 0,
    val speedUp: Int = 1,
    val dropGps: Boolean = false,
    val inTunnel: Boolean = false,
)

/**
 * Debug builds only. Stands in for GPS: passes real GPS fixes through, or plays a test route
 * loaded from a KML/KMZ file instead. Either way, [setDropGps] cuts the signal, as in a tunnel.
 *
 * With a route loaded, the meter runs on a simulated clock that can go 1x, 5x, 20x or 60x real
 * time, so a 25 minute route replays in under half a minute and still gives the fare it would at
 * 1x: fixes carry route-time stamps one second apart at every speed. The route starts when the
 * trip starts, keeps going while the meter is paused (the car still moves), and the car parks at
 * the last point when it ends. On arrival the clock drops back to 1x, so the time it takes to press
 * Stop is charged as it would be in a real cab rather than 60 times over. All calls are on the main
 * thread.
 */
class SimulatedGps(private val real: GpsLocationSource) : LocationSource {
    private val simClock = SimClock()
    private val handler = Handler(Looper.getMainLooper())
    private var replay: RouteReplay? = null
    private var routeStart = 0L
    private var nextFixAt = 0L
    private var onFix: ((LocationFix) -> Unit)? = null

    /** The speed picked on the panel; each trip starts at it, though arrival drops to 1x. */
    private var chosenSpeed = 1

    private val _state = MutableStateFlow(SimState())
    val state: StateFlow<SimState> = _state.asStateFlow()

    override val clock: MeterClock get() = simClock

    override fun hasPermission() = real.hasPermission()

    // A replayed route doesn't need location turned on.
    override fun isGpsEnabled() = replay != null || real.isGpsEnabled()

    /** Uses [route] instead of real GPS. Only between trips: the meter's clock changes with it. */
    fun load(route: KmlRoute) {
        val r = RouteReplay(route)
        replay = r
        simClock.reset()
        chosenSpeed = 1
        routeStart = simClock.elapsedMillis()
        _state.update {
            SimState(route = route, lengthMetres = r.lengthMetres, durationMillis = r.durationMillis, dropGps = it.dropGps)
        }
    }

    /** Goes back to real GPS. Only between trips. */
    fun clear() {
        stopReplay()
        replay = null
        simClock.reset()
        chosenSpeed = 1
        _state.update { SimState(dropGps = it.dropGps) }
    }

    /** Plays the route [factor] times faster than real time (1, 5, 20 or 60). Only with a route. */
    fun setSpeedUp(factor: Int) {
        if (replay == null) return
        chosenSpeed = factor
        applySpeed(factor)
    }

    private fun applySpeed(factor: Int) {
        simClock.setSpeed(factor)
        _state.update { it.copy(speedUp = factor) }
    }

    /** Cuts GPS (true) or brings it back (false), as if driving into and out of a tunnel. */
    fun setDropGps(drop: Boolean) {
        _state.update { it.copy(dropGps = drop) }
    }

    override fun onTripStarted() {
        // Each trip drives the route from the start, at the speed picked on the panel.
        if (replay != null) applySpeed(chosenSpeed)
        routeStart = simClock.elapsedMillis()
        replay?.let { simClock.realTimeFrom = routeStart + it.durationMillis }
        nextFixAt = routeStart
        _state.update { it.copy(progressMillis = 0) }
    }

    override fun start(onFix: (LocationFix) -> Unit, onGpsEnabledChanged: (Boolean) -> Unit) {
        stop()
        if (replay == null) {
            real.start({ fix -> if (!_state.value.dropGps) onFix(fix) }, onGpsEnabledChanged)
            return
        }
        this.onFix = onFix
        // Positions passed while paused are not sent; the meter starts again from the next one.
        nextFixAt = maxOf(nextFixAt, simClock.elapsedMillis())
        handler.post(tick)
    }

    override fun stop() {
        real.stop()
        stopReplay()
    }

    private fun stopReplay() {
        handler.removeCallbacks(tick)
        onFix = null
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            val r = replay ?: return
            val send = onFix ?: return
            val now = simClock.elapsedMillis()
            // One fix a second of route time, like real GPS; several per tick when sped up.
            while (nextFixAt <= now) {
                if (!_state.value.dropGps) {
                    r.fixAt(nextFixAt - routeStart)?.let { send(LocationFix(it.latitude, it.longitude, it.accuracyMetres, nextFixAt)) }
                }
                nextFixAt += FIX_INTERVAL_MILLIS
            }
            val progress = now - routeStart
            // Parked at the end: the clock is already back to real time (see SimClock.realTimeFrom),
            // so show 1x on the panel too.
            if (progress >= r.durationMillis && _state.value.speedUp != 1) applySpeed(1)
            _state.update { it.copy(progressMillis = progress, inTunnel = r.inTunnel(progress)) }
            handler.postDelayed(this, TICK_MILLIS)
        }
    }

    private companion object {
        const val FIX_INTERVAL_MILLIS = 1_000L
        const val TICK_MILLIS = 100L
    }
}

/**
 * A clock that can run faster than real time. It never goes backwards, so it can drive the meter;
 * [reset] (between trips only) puts it back in step with the phone's clocks.
 */
private class SimClock : MeterClock {
    private var realBase = 0L
    private var simBase = 0L
    private var wallAtSimBase = 0L
    private var speed = 1

    /**
     * Clock time at which a sped-up clock falls back to real time by itself: the end of the route.
     * Done in the clock rather than on a tick, because at 60x a tick that runs 100 ms late would
     * already have charged 6 s of extra waiting.
     */
    var realTimeFrom = Long.MAX_VALUE

    init {
        reset()
    }

    fun reset() {
        realBase = SystemClock.elapsedRealtime()
        simBase = realBase
        wallAtSimBase = System.currentTimeMillis()
        speed = 1
        realTimeFrom = Long.MAX_VALUE
    }

    fun setSpeed(factor: Int) {
        val sim = elapsedMillis()
        wallAtSimBase += sim - simBase
        simBase = sim
        realBase = SystemClock.elapsedRealtime()
        speed = factor
    }

    override fun elapsedMillis(): Long {
        val real = SystemClock.elapsedRealtime() - realBase
        val sim = simBase + real * speed
        if (speed == 1 || simBase >= realTimeFrom || sim <= realTimeFrom) return sim
        // Sped up until realTimeFrom, real time after it.
        return realTimeFrom + (real - (realTimeFrom - simBase) / speed)
    }

    override fun instant(): Instant = Instant.ofEpochMilli(wallAtSimBase + (elapsedMillis() - simBase))
}
