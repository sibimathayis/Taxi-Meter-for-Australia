package au.taximeter.fare.route

import au.taximeter.fare.Money
import au.taximeter.fare.toll.Polyline
import au.taximeter.fare.toll.RoutePoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

/** How the way to a [TrackPoint] from the one before it was charged (KAN-36). */
@Serializable
enum class Leg {
    /** First position after Start or Resume: nothing driven is charged on the way here. */
    START,

    /** Moving at or above the speed threshold: charged at the distance rate. */
    DISTANCE,

    /** Stopped or below the speed threshold (26 km/h in NSW): charged as waiting time. */
    WAITING,

    /** GPS was lost (a tunnel): the distance is charged, and any time left over as waiting. */
    GAP,
}

/** One GPS position on a trip's route, when it was taken, and how the way to it was charged. */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    /** Milliseconds since the meter started. */
    val t: Long,
    val leg: Leg = Leg.DISTANCE,
    /** Milliseconds charged as waiting time on the way here (for [Leg.START], before this first position). */
    val w: Long = 0,
    /** Milliseconds charged as waiting time here after arriving, until Pause or Stop. */
    val after: Long = 0,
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
    /** The waiting time rate charged on the trip, in cents per minute; 0 if not known. */
    val waitingCentsPerMinute: Double = 0.0,
) {
    val start: TrackPoint? get() = points.firstOrNull()
    val end: TrackPoint? get() = points.lastOrNull()

    /** The time of [p] on the wall clock. */
    fun timeOf(p: TrackPoint): Instant = Instant.parse(startedAt).plusMillis(p.t)

    /** The wall clock time [millis] after the meter started. */
    fun timeAt(millis: Long): Instant = Instant.parse(startedAt).plusMillis(millis)

    /** Total time charged as waiting, in milliseconds. */
    val waitingMillis: Long get() = points.sumOf { it.w + it.after }

    /**
     * Where waiting time was charged (KAN-36): each stretch of waiting, joined up when one follows
     * straight on from another, placed where it began. Stretches shorter than [minSeconds] are left
     * out, so slowing for a corner doesn't put a pin on the map; they still count in [waitingMillis].
     */
    fun waitingPeriods(minSeconds: Long = 15): List<WaitingPeriod> {
        // Each piece of waiting: where it was, when it began and how long it lasted.
        data class Piece(val at: TrackPoint, val start: Long, val millis: Long)
        val pieces = mutableListOf<Piece>()
        points.forEachIndexed { i, p ->
            val before = points.getOrNull(i - 1)
            if (p.w > 0) {
                when (p.leg) {
                    Leg.START -> pieces += Piece(p, p.t - p.w, p.w)
                    // Slow driving or a tunnel: the waiting began at the previous position.
                    Leg.WAITING, Leg.GAP, Leg.DISTANCE -> pieces += Piece(before ?: p, p.t - p.w, p.w)
                }
            }
            if (p.after > 0) pieces += Piece(p, p.t, p.after)
        }
        val periods = mutableListOf<WaitingPeriod>()
        var current: Piece? = null
        for (piece in pieces) {
            val c = current
            current = if (c != null && piece.start - (c.start + c.millis) <= JOIN_MILLIS) {
                c.copy(millis = piece.start + piece.millis - c.start)
            } else {
                c?.let { periods += period(it.at, it.start, it.millis) }
                piece
            }
        }
        current?.let { periods += period(it.at, it.start, it.millis) }
        return periods.filter { it.millis >= minSeconds * 1000 }
    }

    /**
     * The route split into stretches charged the same way, for colouring the line on the map. Each
     * stretch starts at the last point of the one before, so the line has no breaks.
     */
    fun stretches(): List<Stretch> {
        val out = mutableListOf<Stretch>()
        var current = mutableListOf<TrackPoint>()
        var leg: Leg? = null
        for (i in 1 until points.size) {
            val p = points[i]
            if (p.leg != leg) {
                if (leg != null) out += Stretch(leg, current)
                leg = p.leg
                current = mutableListOf(points[i - 1])
            }
            current += p
        }
        if (leg != null) out += Stretch(leg, current)
        return out
    }

    private fun period(at: TrackPoint, start: Long, millis: Long) = WaitingPeriod(
        at = at,
        startMillis = start,
        millis = millis,
        charge = if (waitingCentsPerMinute > 0) Money(Math.round(millis / 60_000.0 * waitingCentsPerMinute)) else null,
    )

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
        /** Waiting pieces closer together than this are one period. */
        private const val JOIN_MILLIS = 1_000L

        private val json = Json { ignoreUnknownKeys = true }

        /** Reads a saved route, or null if the text isn't one. */
        fun fromJson(text: String): TripRoute? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        private fun fmt(v: Double) = String.format(Locale.ROOT, "%.6f", v)
        private fun coords(p: TrackPoint) = "${fmt(p.lat)},${fmt(p.lon)}"
        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}

/** A stretch of the trip charged as waiting time (KAN-36), for a pin on the route map. */
data class WaitingPeriod(
    /** Where the taxi was when the waiting began. */
    val at: TrackPoint,
    /** When it began, in milliseconds since the meter started. */
    val startMillis: Long,
    val millis: Long,
    /** About what it cost at the trip's waiting rate, or null if the rate isn't known. */
    val charge: Money?,
) {
    val endMillis: Long get() = startMillis + millis
}

/** Part of the route charged one way ([leg]), as a line through [points]. */
data class Stretch(val leg: Leg, val points: List<TrackPoint>)
