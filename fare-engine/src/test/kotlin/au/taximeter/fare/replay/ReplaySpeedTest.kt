package au.taximeter.fare.replay

import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.trip.CompletedTrip
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.TripMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

/**
 * KAN-17: the debug test route panel replays at 1x, 5x, 20x or 60x. This replays the Home to Work
 * route the way the app's SimulatedGps does (a sped-up clock that falls back to real time at the end
 * of the route, a tick every 100 ms of real time sending every fix due, one fix a second of route
 * time) and checks every speed charges what 1x does.
 */
class ReplaySpeedTest {
    private val nsw = TariffLoader.forState("NSW")
    private val dayStart = Instant.parse("2026-11-30T23:00:00Z") // Tuesday 10:00 Sydney
    private val route = KmlParser.parse(javaClass.getResourceAsStream("/routes/home-to-work.kml")!!.readBytes())
    private val harbourTunnel = route.copy(
        points = route.points.map { p ->
            if (p.longitude in 151.212..151.215 && p.latitude in -33.862..-33.850) p.copy(tunnel = true) else p
        },
    )

    /**
     * Drives [route] at [speedUp] and presses Stop [reactionMillis] of real time after the panel
     * shows "Arrived". [dropToRealTimeOnArrival] is what SimulatedGps does since KAN-17; [lateTicks]
     * delays some ticks, as a busy main thread would.
     */
    private fun drive(
        route: KmlRoute,
        speedUp: Int,
        reactionMillis: Long = 1_500,
        dropToRealTimeOnArrival: Boolean = true,
        lateTicks: Random? = null,
    ): CompletedTrip {
        val replay = RouteReplay(route)
        // Simulated clock: route time = simBase + (real - realBase) * speed, as in SimClock.
        var real = 0L
        var realBase = 0L
        var simBase = 0L
        var speed = speedUp
        val realTimeFrom = if (dropToRealTimeOnArrival) replay.durationMillis else Long.MAX_VALUE
        fun sim(): Long {
            val r = real - realBase
            val s = simBase + r * speed
            if (speed == 1 || simBase >= realTimeFrom || s <= realTimeFrom) return s
            return realTimeFrom + (r - (realTimeFrom - simBase) / speed)
        }

        val meter = TripMeter(nsw, "urban")
        meter.start(dayStart, 0)
        var nextFixAt = 0L
        var arrivedAt: Long? = null
        while (true) {
            val now = sim()
            while (nextFixAt <= now) {
                replay.fixAt(nextFixAt)?.let { meter.onLocation(LocationFix(it.latitude, it.longitude, it.accuracyMetres, nextFixAt)) }
                nextFixAt += 1_000
            }
            meter.reading(now) // the screen reads the meter between fixes; it must not change the fare
            if (now >= replay.durationMillis) {
                if (arrivedAt == null) arrivedAt = real
                if (dropToRealTimeOnArrival && speed != 1) {
                    simBase = now; realBase = real; speed = 1
                }
            }
            var delay = 100L
            if (lateTicks != null && lateTicks.nextInt(20) == 0) delay += lateTicks.nextLong(400)
            val stopAt = arrivedAt?.plus(reactionMillis)
            if (stopAt != null && real + delay >= stopAt) {
                real = stopAt
                return meter.stop(dayStart, sim())
            }
            real += delay
        }
    }

    private fun assertSameTrip(expected: CompletedTrip, actual: CompletedTrip, label: String) {
        assertEquals("$label distance", expected.distanceKm, actual.distanceKm, 0.001)
        assertEquals("$label GPS gaps", expected.gpsGaps, actual.gpsGaps)
        assertEquals("$label gap distance", expected.gapDistanceKm, actual.gapDistanceKm, 0.001)
        // The 1x run sees "Arrived" up to one 100 ms tick after the end, like the app.
        assertEquals("$label waiting", expected.waitingSeconds, actual.waitingSeconds, 0.2)
        assertEquals("$label fare", expected.fare.total.cents.toDouble(), actual.fare.total.cents.toDouble(), 1.0)
    }

    @Test
    fun everySpeedChargesWhat1xDoes() {
        for (r in listOf(route, harbourTunnel)) {
            val atRealTime = drive(r, 1)
            for (speed in listOf(5, 20, 60)) {
                val sped = drive(r, speed)
                assertSameTrip(atRealTime, sped, "${r.tunnelCount} tunnel(s) at ${speed}x")
                println("%s, %dx: %.3f km, waiting %.1f s, gaps %d, fare %s (1x %s)".format(
                    if (r.tunnelCount == 0) "Home to Work" else "Home to Work + Harbour Tunnel",
                    speed, sped.distanceKm, sped.waitingSeconds, sped.gpsGaps, sped.fare.total, atRealTime.fare.total))
            }
        }
    }

    @Test
    fun lateTicksDontChangeTheFare() {
        // Fixes carry route-time stamps, so a tick that runs late just sends more of them at once.
        val atRealTime = drive(harbourTunnel, 1)
        val sped = drive(harbourTunnel, 60, lateTicks = Random(17))
        assertSameTrip(atRealTime, sped, "60x with late ticks")
    }

    @Test
    fun withoutDroppingTo1xOnArrivalTheWaitForStopIsCharged60Times() {
        // Why SimulatedGps drops to 1x on arrival: 1.5 s to press Stop is 90 s of waiting at 60x,
        // plus up to 6 s parked before the 100 ms tick even notices the car has arrived.
        val atRealTime = drive(route, 1)
        val sped = drive(route, 60, dropToRealTimeOnArrival = false)
        val extra = sped.waitingSeconds - atRealTime.waitingSeconds
        assertTrue("extra waiting $extra s", extra in 1.5 * 59 - 0.5..1.5 * 59 + 6.5)
        assertTrue(sped.fare.total.cents > atRealTime.fare.total.cents)
        println("60x without dropping to 1x: %.0f s more waiting, fare %s instead of %s"
            .format(extra, sped.fare.total, atRealTime.fare.total))
    }
}
