package au.taximeter.fare.replay

import au.taximeter.fare.toll.Polyline
import au.taximeter.fare.toll.RoutePoint
import kotlin.math.cos
import kotlin.math.sin

/** A position replay sends as GPS, with the accuracy it claims. */
data class ReplayFix(val latitude: Double, val longitude: Double, val accuracyMetres: Double)

/**
 * Plays a [KmlRoute] back as a car driving it: [fixAt] says where the car is a given time after
 * setting off, or null where GPS would be lost (in a tunnel).
 *
 * Timing comes from the file's times when it has them (points without a time get one in
 * proportion to distance between the timed points around them), otherwise the car drives at a
 * steady [speedKmh]. Once the route ends, the car stays parked at the last point.
 *
 * For the first [exitNoiseFixes] seconds after a tunnel, fixes are scattered by tens of metres and
 * report a poor accuracy, the way GPS settles after a tunnel; the meter is expected to skip them.
 */
class RouteReplay(
    route: KmlRoute,
    val speedKmh: Double = DEFAULT_SPEED_KMH,
    private val exitNoiseFixes: Int = 3,
) {
    private val points = route.points
    /** Time from setting off at which the car reaches each point. */
    private val offsets: LongArray = timeline(points, speedKmh)

    /** Time to drive the whole route. */
    val durationMillis: Long get() = offsets.last()

    /** Length of the route in metres, following every point (tunnels included). */
    val lengthMetres: Double = (1 until points.size).sumOf { distance(points[it - 1], points[it]) }

    /** Times at which the car leaves each tunnel, to add GPS noise after them. */
    private val tunnelExits: List<Long> = points.indices
        .filter { i -> i > 0 && points[i - 1].tunnel && !points[i].tunnel }
        .map { offsets[it] }

    /** True if the car is in a tunnel at [millis] after setting off. */
    fun inTunnel(millis: Long): Boolean {
        val i = segmentAt(millis) ?: return false
        return points[i].tunnel || points[i + 1].tunnel
    }

    /** The car's position [millis] after setting off, or null if GPS is lost there (a tunnel). */
    fun fixAt(millis: Long): ReplayFix? {
        val t = millis.coerceAtLeast(0)
        if (t >= durationMillis) return points.last().let { ReplayFix(it.latitude, it.longitude, GOOD_ACCURACY) }
        val i = segmentAt(t)!!
        val a = points[i]
        val b = points[i + 1]
        if (a.tunnel || b.tunnel) return null
        val span = offsets[i + 1] - offsets[i]
        val f = if (span == 0L) 1.0 else (t - offsets[i]).toDouble() / span
        val lat = a.latitude + (b.latitude - a.latitude) * f
        val lon = a.longitude + (b.longitude - a.longitude) * f
        val sinceExit = tunnelExits.filter { it <= t }.maxOrNull()?.let { t - it }
        if (sinceExit != null && sinceExit < exitNoiseFixes * 1000L) {
            // Deterministic scatter, so a replay gives the same fare every time.
            val angle = (t / 1000 % 8) * Math.PI / 4
            val metres = 40.0
            return ReplayFix(
                lat + metres * cos(angle) / METRES_PER_DEGREE,
                lon + metres * sin(angle) / (METRES_PER_DEGREE * cos(Math.toRadians(lat))),
                NOISY_ACCURACY,
            )
        }
        return ReplayFix(lat, lon, GOOD_ACCURACY)
    }

    /** Index of the segment (points i to i + 1) the car is on at [millis], or null past the end. */
    private fun segmentAt(millis: Long): Int? {
        if (millis >= durationMillis) return null
        var lo = 0
        var hi = offsets.size - 1
        // Largest i with offsets[i] <= millis.
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (offsets[mid] <= millis) lo = mid else hi = mid - 1
        }
        return lo.coerceAtMost(points.size - 2)
    }

    companion object {
        const val DEFAULT_SPEED_KMH = 50.0
        const val GOOD_ACCURACY = 5.0
        const val NOISY_ACCURACY = 60.0
        private const val METRES_PER_DEGREE = 6_371_008.8 * Math.PI / 180

        private fun distance(a: ReplayPoint, b: ReplayPoint) =
            Polyline.distanceMetres(RoutePoint(a.latitude, a.longitude), RoutePoint(b.latitude, b.longitude))

        private fun timeline(points: List<ReplayPoint>, speedKmh: Double): LongArray {
            require(points.size >= 2) { "A route needs at least two points" }
            require(speedKmh > 0) { "Speed must be positive" }
            val metresPerMilli = speedKmh / 3600.0
            val cumulative = DoubleArray(points.size)
            for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + distance(points[i - 1], points[i])
            val steady = LongArray(points.size) { (cumulative[it] / metresPerMilli).toLong() }

            // Use the file's times if there are at least two and they never go backwards.
            val timed = points.indices.filter { points[it].time != null }
            if (timed.size < 2) return steady
            val ms = timed.map { points[it].time!!.toEpochMilli() }
            if (ms.zipWithNext().any { (a, b) -> b < a }) return steady

            val out = LongArray(points.size)
            val first = timed.first()
            val last = timed.last()
            val origin = ms.first()
            // Before the first timed point and after the last, drive at the steady speed.
            for (i in 0..first) out[i] = steady[i] - steady[first]
            for (k in 0 until timed.size - 1) {
                val i = timed[k]
                val j = timed[k + 1]
                val ti = ms[k] - origin
                val tj = ms[k + 1] - origin
                val span = cumulative[j] - cumulative[i]
                for (p in i..j) {
                    val f = if (span == 0.0) (p - i).toDouble() / (j - i).coerceAtLeast(1) else (cumulative[p] - cumulative[i]) / span
                    out[p] = ti + ((tj - ti) * f).toLong()
                }
            }
            for (i in last + 1 until points.size) out[i] = out[last] + steady[i] - steady[last]
            // Shift so the route starts at zero.
            val shift = out[0]
            for (i in out.indices) out[i] -= shift
            return out
        }
    }
}
