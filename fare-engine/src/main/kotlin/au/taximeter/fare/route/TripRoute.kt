package au.taximeter.fare.route

import au.taximeter.fare.toll.Polyline
import au.taximeter.fare.toll.RoutePoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

/** One GPS position on a trip's route, and when it was taken. */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    /** Milliseconds since the meter started. */
    val t: Long,
) {
    val point: RoutePoint get() = RoutePoint(lat, lon)
}

/**
 * The route a trip took (KAN-35): every GPS position the meter used, in order, so the passenger can
 * see it on a map, open it in Google Maps or share it as a GPX file. Kept in its own file per trip,
 * so the trip history stays small.
 */
@Serializable
data class TripRoute(
    /** The trip's id ([au.taximeter.fare.history.TripRecord.id]). */
    val tripId: Long,
    /** When the meter started, ISO-8601. */
    val startedAt: String,
    val points: List<TrackPoint>,
) {
    val start: TrackPoint? get() = points.firstOrNull()
    val end: TrackPoint? get() = points.lastOrNull()

    /** The time of [p] on the wall clock. */
    fun timeOf(p: TrackPoint): Instant = Instant.parse(startedAt).plusMillis(p.t)

    /**
     * A Google Maps directions link from pick-up to drop-off through up to [maxWaypoints] points
     * spread evenly along the route, so Google draws close to the road the taxi took. Google picks
     * its own roads between waypoints, so this is an approximation of the route; the in-app map and
     * the GPX file show it exactly. Null when the route has fewer than two points.
     */
    fun googleMapsUrl(maxWaypoints: Int = 8): String? {
        if (points.size < 2) return null
        val via = waypoints(maxWaypoints)
        return buildString {
            append("https://www.google.com/maps/dir/?api=1")
            append("&origin=").append(coords(points.first()))
            append("&destination=").append(coords(points.last()))
            append("&travelmode=driving")
            if (via.isNotEmpty()) append("&waypoints=").append(via.joinToString("%7C") { coords(it) })
        }
    }

    /** Points between the ends, evenly spaced by distance along the route. */
    internal fun waypoints(max: Int): List<TrackPoint> {
        if (points.size < 3 || max <= 0) return emptyList()
        val along = DoubleArray(points.size)
        for (i in 1 until points.size) along[i] = along[i - 1] + Polyline.distanceMetres(points[i - 1].point, points[i].point)
        val total = along.last()
        if (total <= 0) return emptyList()
        val chosen = mutableListOf<TrackPoint>()
        var i = 1
        for (k in 1..max) {
            val target = total * k / (max + 1)
            while (i < points.size - 1 && along[i] < target - 0.5) i++
            if (i >= points.size - 1) break
            if (chosen.lastOrNull() !== points[i]) chosen.add(points[i])
        }
        return chosen
    }

    /** The route as a GPX 1.1 track, which most map apps (OsmAnd, Google Earth, Google My Maps) can open. */
    fun toGpx(name: String): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="Taxi Meter for Australia" xmlns="http://www.topografix.com/GPX/1/1">""")
        appendLine("  <trk>")
        appendLine("    <name>${escape(name)}</name>")
        appendLine("    <trkseg>")
        points.forEach { p ->
            appendLine("""      <trkpt lat="${fmt(p.lat)}" lon="${fmt(p.lon)}"><time>${timeOf(p)}</time></trkpt>""")
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        append("</gpx>")
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads a saved route, or null if the text isn't one. */
        fun fromJson(text: String): TripRoute? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        private fun fmt(v: Double) = String.format(Locale.ROOT, "%.6f", v)
        private fun coords(p: TrackPoint) = "${fmt(p.lat)},${fmt(p.lon)}"
        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
