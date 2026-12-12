package au.taximeter.fare.fees

import au.taximeter.fare.Money
import au.taximeter.fare.toll.RoutePoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A circle around an airport terminal, in WGS84 degrees and metres. */
data class FeeZone(val name: String, val latitude: Double, val longitude: Double, val radiusMetres: Double) {
    fun contains(point: RoutePoint): Boolean = distanceMetres(latitude, longitude, point.latitude, point.longitude) <= radiusMetres
}

/**
 * A fee an airport charges taxis that is passed on to the passenger, such as Sydney Airport's access fee
 * (KAN-30). It applies when the trip is picked up inside one of [zones], or dropped off there if [dropOff].
 */
data class AirportFee(
    val id: String,
    /** State code, for example `NSW`. */
    val state: String,
    /** For example `Sydney Airport`; shown on the trip summary and receipt. */
    val airport: String,
    val amount: Money,
    val pickUp: Boolean,
    val dropOff: Boolean,
    val zones: List<FeeZone>,
    /** Where the amount comes from, with a link. */
    val source: String,
) {
    /** True if a trip from [pickUpPoint] to [dropOffPoint] pays this fee. */
    fun appliesTo(pickUpPoint: RoutePoint?, dropOffPoint: RoutePoint?): Boolean =
        (pickUp && pickUpPoint != null && zones.any { it.contains(pickUpPoint) }) ||
            (dropOff && dropOffPoint != null && zones.any { it.contains(dropOffPoint) })
}

/** The airport fees for every state, bundled in `src/main/resources/fees/airport-fees.json`. */
class AirportFees(val fees: List<AirportFee>) {

    /**
     * The fees a trip in [state] that drove [route] pays: the first point is where the passenger was
     * picked up and the last where they were dropped off. Each fee is charged at most once.
     */
    fun forTrip(state: String, route: List<RoutePoint>): List<AirportFee> {
        if (route.isEmpty()) return emptyList()
        return fees.filter { it.state.equals(state, ignoreCase = true) && it.appliesTo(route.first(), route.last()) }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        /** The bundled fees. */
        fun bundled(): AirportFees {
            val text = AirportFees::class.java.getResourceAsStream("/fees/airport-fees.json")
                ?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Bundled airport fees are missing")
            return parse(text)
        }

        /** Parses an airport fees file. Throws [IllegalArgumentException] if it is invalid. */
        fun parse(text: String): AirportFees {
            val file = json.decodeFromString(FeesFile.serializer(), text)
            require(file.fees.map { it.id }.toSet().size == file.fees.size) { "Airport fee ids must be unique" }
            return AirportFees(file.fees.map { it.toDomain() })
        }

        private fun FeeFile.toDomain(): AirportFee {
            val cents = BigDecimal(amount).movePointRight(2)
            require(cents.signum() > 0 && cents.stripTrailingZeros().scale() <= 0) { "Bad amount '$amount' for fee '$id'" }
            require(pickUp || dropOff) { "Fee '$id' must apply to pick-up, drop-off or both" }
            require(zones.isNotEmpty()) { "Fee '$id' needs at least one zone" }
            return AirportFee(
                id = id,
                state = state,
                airport = airport,
                amount = Money(cents.longValueExact()),
                pickUp = pickUp,
                dropOff = dropOff,
                zones = zones.map {
                    require(it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) { "Bad position in fee '$id'" }
                    require(it.radiusMetres > 0) { "Zone radius must be positive in fee '$id'" }
                    FeeZone(it.name, it.latitude, it.longitude, it.radiusMetres)
                },
                source = source,
            )
        }
    }
}

@Serializable
private data class FeesFile(val about: String = "", val fees: List<FeeFile>)

@Serializable
private data class FeeFile(
    val id: String,
    val state: String,
    val airport: String,
    val amount: String,
    val pickUp: Boolean,
    val dropOff: Boolean,
    val zones: List<ZoneFile>,
    val source: String,
)

@Serializable
private data class ZoneFile(val name: String, val latitude: Double, val longitude: Double, val radiusMetres: Double)

private const val EARTH_RADIUS_METRES = 6_371_000.0

/** Great-circle distance between two positions, in metres. */
internal fun distanceMetres(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
    val lat1 = Math.toRadians(lat1Deg)
    val lat2 = Math.toRadians(lat2Deg)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(lon2Deg - lon1Deg)
    val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * EARTH_RADIUS_METRES * asin(min(1.0, sqrt(h)))
}
