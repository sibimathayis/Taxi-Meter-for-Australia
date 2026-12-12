package au.taximeter.fare.fees

import au.taximeter.fare.Money
import au.taximeter.fare.toll.RoutePoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * An area such as the Sydney CBD, as a polygon of points. Points within [edgeMetres] of the boundary count as
 * inside, for areas where both sides of the boundary roads are included.
 */
class FareAreaPolygon(val points: List<RoutePoint>, val edgeMetres: Double = 0.0) {
    init {
        require(points.size >= 3) { "An area needs at least 3 points" }
    }

    fun contains(p: RoutePoint): Boolean = inside(p) || nearEdge(p)

    // Ray casting, treating latitude and longitude as flat: fine for an area a few kilometres across.
    private fun inside(p: RoutePoint): Boolean {
        var inside = false
        var j = points.size - 1
        for (i in points.indices) {
            val a = points[i]
            val b = points[j]
            if ((a.latitude > p.latitude) != (b.latitude > p.latitude) &&
                p.longitude < (b.longitude - a.longitude) * (p.latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun nearEdge(p: RoutePoint): Boolean {
        if (edgeMetres <= 0) return false
        // Local flat projection in metres around p.
        val mPerLat = 111_320.0
        val mPerLon = 111_320.0 * cos(Math.toRadians(p.latitude))
        fun xy(q: RoutePoint) = Pair((q.longitude - p.longitude) * mPerLon, (q.latitude - p.latitude) * mPerLat)
        for (i in points.indices) {
            val (ax, ay) = xy(points[i])
            val (bx, by) = xy(points[(i + 1) % points.size])
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val cx = ax + t * dx
            val cy = ay + t * dy
            if (sqrt(cx * cx + cy * cy) <= edgeMetres) return true
        }
        return false
    }
}

/**
 * A fixed fare that replaces the metered fare (KAN-32), such as $60 from Sydney Airport to the CBD. It already
 * includes tolls, airport fees and levies, so none of those are added on top.
 */
data class FixedFare(
    val id: String,
    val state: String,
    /** For example `Sydney Airport fixed fare`. */
    val name: String,
    val standard: Money,
    /** For a maxi-taxi: five or more passengers, or when the passenger asks for one. */
    val maxi: Money,
    val pickUpZones: List<FeeZone>,
    val dropOffArea: FareAreaPolygon,
    val validFrom: LocalDate,
    /** First day it no longer applies. */
    val validUntil: LocalDate,
    val timeZone: ZoneId,
    val source: String,
) {
    fun activeOn(at: Instant): Boolean {
        val day = at.atZone(timeZone).toLocalDate()
        return !day.isBefore(validFrom) && day.isBefore(validUntil)
    }

    fun pickedUpIn(point: RoutePoint): Boolean = pickUpZones.any { it.contains(point) }

    /** True if a trip that started at [startedAt] and drove [route] is charged this fixed fare. */
    fun appliesTo(route: List<RoutePoint>, startedAt: Instant): Boolean =
        route.isNotEmpty() && activeOn(startedAt) && pickedUpIn(route.first()) && dropOffArea.contains(route.last())

    fun amount(maxiTaxi: Boolean): Money = if (maxiTaxi) maxi else standard
}

/** The bundled fixed fares, from `src/main/resources/fees/fixed-fares.json`. */
class FixedFares(val fares: List<FixedFare>) {

    /** The fixed fare for a finished trip, or null if it is charged on the meter. */
    fun forTrip(state: String, route: List<RoutePoint>, startedAt: Instant): FixedFare? =
        fares.firstOrNull { it.state.equals(state, ignoreCase = true) && it.appliesTo(route, startedAt) }

    /**
     * The fixed fare a trip picked up at [pickUp] would get if it ends in the fare's area, so the meter can show
     * it during the trip.
     */
    fun offeredFrom(state: String, pickUp: RoutePoint, at: Instant): FixedFare? =
        fares.firstOrNull { it.state.equals(state, ignoreCase = true) && it.activeOn(at) && it.pickedUpIn(pickUp) }

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        fun bundled(airportFees: AirportFees = AirportFees.bundled()): FixedFares {
            val text = FixedFares::class.java.getResourceAsStream("/fees/fixed-fares.json")
                ?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Bundled fixed fares are missing")
            return parse(text, airportFees)
        }

        fun parse(text: String, airportFees: AirportFees): FixedFares {
            val file = json.decodeFromString(FixedFaresFile.serializer(), text)
            return FixedFares(
                file.fixedFares.map { f ->
                    val pickUp = airportFees.fees.firstOrNull { it.id == f.pickUpAt }
                        ?: throw IllegalArgumentException("Fixed fare '${f.id}' refers to unknown airport fee '${f.pickUpAt}'")
                    val from = LocalDate.parse(f.validFrom)
                    val until = LocalDate.parse(f.validUntil)
                    require(from.isBefore(until)) { "Fixed fare '${f.id}' ends before it starts" }
                    require(f.dropOffArea.all { it.size == 2 }) { "Fixed fare '${f.id}' area points need a latitude and a longitude" }
                    FixedFare(
                        id = f.id,
                        state = f.state,
                        name = f.name,
                        standard = money(f.standard),
                        maxi = money(f.maxi),
                        pickUpZones = pickUp.zones,
                        dropOffArea = FareAreaPolygon(f.dropOffArea.map { RoutePoint(it[0], it[1]) }, f.edgeMetres),
                        validFrom = from,
                        validUntil = until,
                        timeZone = ZoneId.of(f.timeZone),
                        source = f.source,
                    )
                },
            )
        }

        private fun money(text: String): Money {
            val cents = BigDecimal(text).movePointRight(2)
            require(cents.signum() > 0 && cents.stripTrailingZeros().scale() <= 0) { "Bad amount '$text'" }
            return Money(cents.longValueExact())
        }
    }
}

@Serializable
private data class FixedFaresFile(val about: String = "", val fixedFares: List<FixedFareFile>)

@Serializable
private data class FixedFareFile(
    val id: String,
    val state: String,
    val name: String,
    val pickUpAt: String,
    val standard: String,
    val maxi: String,
    val validFrom: String,
    val validUntil: String,
    val timeZone: String,
    val edgeMetres: Double = 0.0,
    val dropOffArea: List<List<Double>>,
    val source: String,
)
