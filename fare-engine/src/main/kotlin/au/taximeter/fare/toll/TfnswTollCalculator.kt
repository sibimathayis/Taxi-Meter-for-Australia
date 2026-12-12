package au.taximeter.fare.toll

import au.taximeter.fare.Money
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.temporal.ChronoUnit

/** The outcome of looking up the tolls for a finished trip. */
sealed interface TollLookup {
    /** Tolls were charged on the route, one entry for each toll, so the driver can remove any one of them. */
    data class Found(val tolls: List<TollCharge>) : TollLookup {
        init {
            require(tolls.isNotEmpty()) { "Found needs at least one toll" }
        }

        /** All tolls together. */
        val amount: Money get() = tolls.fold(Money.ZERO) { sum, t -> sum + t.amount }

        /** The toll roads used, for example "Lane Cove Tunnel". */
        val roads: List<String> get() = tolls.flatMap { it.roads }.distinct()
    }

    /** The route was matched and used no toll roads. */
    data object NoTolls : TollLookup

    /** The lookup could not give a reliable answer; the driver should add any toll by hand. */
    data class Failed(val reason: String) : TollLookup
}

/** One toll charged on the trip: the toll road (or roads, for a combined charge) and its price. */
data class TollCharge(val roads: List<String>, val amount: Money) {
    /** What the summary shows, for example "Lane Cove Tunnel". */
    val name: String get() = roads.joinToString(", ").ifBlank { "Toll road" }
}

/** Works out the tolls a trip incurred from the route the taxi drove. */
fun interface TollCalculator {
    /** Blocking: call it off the main thread. */
    fun lookup(route: List<RoutePoint>, departure: Instant): TollLookup
}

/** Sends a JSON POST and returns the status code and body. Swappable so tests need no network. */
fun interface JsonPost {
    fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String>
}

/**
 * Looks up tolls with the free Transport for NSW Toll Calculator API (v2, Match endpoint), from
 * the TfNSW Open Data Hub: https://opendata.transport.nsw.gov.au/dataset/toll-calculator-api
 *
 * The driven route is sent as an encoded polyline with the trip's start time, so time-of-day
 * prices apply. TfNSW gives the result as an estimate, and it covers NSW toll roads only, so the
 * driver must be able to change it. A free API key from the Open Data Hub is needed (the default
 * plan allows 5 requests a second and 60,000 a day).
 *
 * Fare rules (Point to Point Transport (Fares) Order 2025 No 2, cl 2(c)): tolls incurred during the
 * hiring are added to the fare, and no return toll is charged. Northbound Harbour Bridge and Tunnel
 * trips are free, and the API already prices them at $0.
 */
class TfnswTollCalculator(
    private val apiKey: String,
    private val http: JsonPost = UrlConnectionJsonPost,
    private val url: String = MATCH_URL,
    /** Matches below this confidence (0 to 1) are not trusted. */
    private val minConfidence: Double = 0.7,
) : TollCalculator {
    init {
        require(apiKey.isNotBlank()) { "A TfNSW Open Data API key is needed" }
    }

    override fun lookup(route: List<RoutePoint>, departure: Instant): TollLookup {
        val points = Polyline.thin(route)
        if (points.size < 2) return TollLookup.Failed("Not enough GPS points to work out tolls")
        val polyline = Polyline.encode(points)
        // GPS points can sit off the mapped road, so try a tight match first and then looser ones,
        // as TfNSW suggests on its developer forum.
        var reason = "The toll calculator couldn't match the route"
        for (accuracy in ACCURACIES) {
            val attempt = try {
                request(polyline, departure, accuracy)
            } catch (e: IOException) {
                return TollLookup.Failed("Couldn't reach the toll calculator (${e.message ?: "network error"})")
            }
            when (attempt) {
                is Attempt.Done -> return attempt.result
                is Attempt.Retry -> reason = attempt.reason
            }
        }
        return TollLookup.Failed(reason)
    }

    private fun request(polyline: String, departure: Instant, accuracy: Int): Attempt {
        val body = json.encodeToString(
            MatchRequest.serializer(),
            MatchRequest(
                polyline = polyline,
                vehicleClass = "A",
                departureTime = departure.truncatedTo(ChronoUnit.SECONDS).toString(),
                accuracy = accuracy,
            ),
        )
        val (status, text) = http.post(
            url,
            mapOf(
                "Authorization" to "apikey $apiKey",
                "Content-Type" to "application/json",
                "Accept" to "application/json",
            ),
            body,
        )
        return parse(status, text)
    }

    internal fun parse(status: Int, text: String): Attempt {
        when (status) {
            401 -> return Attempt.Done(TollLookup.Failed("The toll calculator rejected the API key"))
            403 -> return Attempt.Done(TollLookup.Failed("The toll calculator is busy or its daily limit was reached"))
        }
        val response = try {
            json.decodeFromString(MatchEnvelope.serializer(), text)
        } catch (e: IllegalArgumentException) {
            return Attempt.Retry("The toll calculator couldn't match the route (HTTP $status)")
        }
        val match = response.tollResponse?.match ?: response.match
            ?: return Attempt.Retry("The toll calculator couldn't match the route (HTTP $status)")
        if (match.confidence < minConfidence) {
            return Attempt.Retry("The route didn't match the road map well enough")
        }
        // With a vehicle class and departure time the API gives one price, so min equals max.
        // If it doesn't, charge the lower one: a driver can add the difference, but an overcharge
        // breaks the fares order.
        val cents = match.minChargeInCents
        if (cents <= 0 || match.tollsCharged.isEmpty()) return Attempt.Done(TollLookup.NoTolls)
        return Attempt.Done(TollLookup.Found(splitTolls(match, cents)))
    }

    /**
     * One [TollCharge] per toll the API charged, skipping $0 ones such as the northbound Harbour
     * Tunnel. If the separate prices don't add up to the trip's total (the API's own total wins),
     * the tolls are given as one combined charge so the fare is never wrong.
     */
    private fun splitTolls(match: Match, totalCents: Long): List<TollCharge> {
        val separate = match.tollsCharged
            .map { toll -> TollCharge(toll.roadNames(), Money(toll.minChargeInCents)) }
            .filter { it.amount > Money.ZERO }
        if (separate.isNotEmpty() && separate.sumOf { it.amount.cents } == totalCents) return separate
        val allRoads = match.tollsCharged.flatMap { it.roadNames() }.distinct()
        return listOf(TollCharge(allRoads, Money(totalCents)))
    }

    private fun TollCharged.roadNames(): List<String> =
        gantryVisits.mapNotNull { it.gantry?.motorwayName?.takeIf(String::isNotBlank) }.distinct()

    companion object {
        const val MATCH_URL = "https://api.transport.nsw.gov.au/v2/roads/toll_calc/match"
        private val ACCURACIES = listOf(15, 30, 50)
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}

/** One request's outcome: a final answer, or a failure worth retrying with a looser accuracy. */
internal sealed interface Attempt {
    data class Done(val result: TollLookup) : Attempt
    data class Retry(val reason: String) : Attempt
}

// The parts of the Match API's JSON that the meter uses. Field names are from the TfNSW Toll
// Calculator API v2 documentation; responses seen in practice wrap "match" in "tollResponse".
@Serializable
internal data class MatchRequest(
    val polyline: String,
    val vehicleClass: String,
    val departureTime: String,
    val accuracy: Int,
)

@Serializable
internal data class MatchEnvelope(val tollResponse: TollResponse? = null, val match: Match? = null)

@Serializable
internal data class TollResponse(val match: Match? = null)

@Serializable
internal data class Match(
    val confidence: Double = 0.0,
    val minChargeInCents: Long = 0,
    val maxChargeInCents: Long = 0,
    val tollsCharged: List<TollCharged> = emptyList(),
)

@Serializable
internal data class TollCharged(
    val minChargeInCents: Long = 0,
    val gantryVisits: List<GantryVisit> = emptyList(),
)

@Serializable
internal data class GantryVisit(val gantry: Gantry? = null)

@Serializable
internal data class Gantry(val motorwayName: String? = null)

/** [JsonPost] over [HttpURLConnection], available on both the JVM and Android. */
object UrlConnectionJsonPost : JsonPost {
    override fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return status to text
        } finally {
            conn.disconnect()
        }
    }
}
