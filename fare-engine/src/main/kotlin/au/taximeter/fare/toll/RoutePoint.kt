package au.taximeter.fare.toll

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** A position on the route the taxi drove, in WGS84 degrees. */
data class RoutePoint(val latitude: Double, val longitude: Double)

/** Encoding and thinning of a driven route, so it can be sent to a toll lookup. */
object Polyline {
    /**
     * Encodes [points] with Google's encoded polyline algorithm (5 decimal places), the format the
     * Transport for NSW Toll Calculator expects.
     * See https://developers.google.com/maps/documentation/utilities/polylinealgorithm
     */
    fun encode(points: List<RoutePoint>): String {
        val out = StringBuilder()
        var lastLat = 0L
        var lastLng = 0L
        for (p in points) {
            val lat = (p.latitude * 1e5).roundToLong()
            val lng = (p.longitude * 1e5).roundToLong()
            encodeValue(lat - lastLat, out)
            encodeValue(lng - lastLng, out)
            lastLat = lat
            lastLng = lng
        }
        return out.toString()
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
            v = v shr 5
        }
        out.append((v + 63).toInt().toChar())
    }

    /**
     * Drops points closer than [minSpacingMetres] to the last kept point, so a trip with a fix every
     * second becomes a short request. The first and last points are always kept.
     */
    fun thin(points: List<RoutePoint>, minSpacingMetres: Double = 30.0): List<RoutePoint> {
        if (points.size <= 2) return points
        val kept = mutableListOf(points.first())
        for (i in 1 until points.size - 1) {
            if (distanceMetres(kept.last(), points[i]) >= minSpacingMetres) kept.add(points[i])
        }
        kept.add(points.last())
        return kept
    }

    /** Great-circle (haversine) distance in metres. */
    fun distanceMetres(a: RoutePoint, b: RoutePoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * 6_371_008.8 * asin(min(1.0, sqrt(h)))
    }
}
