package au.taximeter.fare.toll

import au.taximeter.fare.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

class TfnswTollCalculatorTest {
    private val route = listOf(RoutePoint(-33.79, 151.10), RoutePoint(-33.80, 151.145), RoutePoint(-33.81, 151.18))
    private val departure = Instant.parse("2026-12-01T08:30:00.123Z")

    // Shape of a real Match API response, as posted on the TfNSW developer forum.
    private val laneCove = """
        {"tollResponse":{"match":{"confidence":0.975625,"geometry":"abc","distance":8004.2,"duration":589.1,
         "minChargeInCents":343,"maxChargeInCents":343,"summary":"Lane Cove Tunnel, Epping Road",
         "tollsCharged":[{"chargeType":"Fixed","charges":[{"vehicleClass":"A","chargeInCents":343}],
           "minChargeInCents":343,"maxChargeInCents":343,
           "gantryVisits":[{"gantryRef":"LCE/W-1","distance":4794.48,"duration":347.5,
             "gantry":{"gantryRef":"LCE/W-1","gantryName":"LCE-1 - Lane Cove Tunnel Eastbound and Westbound",
               "motorwayRef":"LCT","motorwayName":"Lane Cove Tunnel","motorwayProvider":"Transurban Linkt",
               "chargeType":"Fixed","latitude":-33.8017,"longitude":151.145}}]}],
         "isCheapest":true}},"message":"Toll Cost loaded successfully","statusCode":200}
    """.trimIndent()

    private class FakePost(vararg val replies: Pair<Int, String>) : JsonPost {
        val bodies = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
            bodies += body
            this.headers += headers
            return replies[minOf(bodies.size - 1, replies.size - 1)]
        }
    }

    @Test
    fun findsTollAndRoad() {
        val http = FakePost(200 to laneCove)
        val result = TfnswTollCalculator("key123", http).lookup(route, departure)
        assertEquals(TollLookup.Found(listOf(TollCharge(listOf("Lane Cove Tunnel"), Money(343)))), result)
        assertEquals("apikey key123", http.headers.single()["Authorization"])
        val body = http.bodies.single()
        assertTrue(body, body.contains("\"departureTime\":\"2026-12-01T08:30:00Z\""))
        assertTrue(body, body.contains("\"vehicleClass\":\"A\""))
        assertTrue(body, body.contains("\"polyline\":\""))
    }

    private fun toll(cents: Long, motorway: String) = """
        {"minChargeInCents":$cents,"maxChargeInCents":$cents,
         "gantryVisits":[{"gantry":{"motorwayName":"$motorway"}}]}
    """.trimIndent()

    private fun matchOf(totalCents: Long, vararg tolls: String) =
        """{"tollResponse":{"match":{"confidence":0.95,"minChargeInCents":$totalCents,"maxChargeInCents":$totalCents,
            "tollsCharged":[${tolls.joinToString(",")}]}}}"""

    @Test
    fun listsEachTollSeparately() {
        val body = matchOf(343 + 913, toll(343, "Lane Cove Tunnel"), toll(913, "M2 Motorway"))
        val result = TfnswTollCalculator("k", FakePost(200 to body)).lookup(route, departure) as TollLookup.Found
        assertEquals(
            listOf(TollCharge(listOf("Lane Cove Tunnel"), Money(343)), TollCharge(listOf("M2 Motorway"), Money(913))),
            result.tolls,
        )
        assertEquals(Money(1_256), result.amount)
        assertEquals(listOf("Lane Cove Tunnel", "M2 Motorway"), result.roads)
    }

    @Test
    fun skipsFreeTolls() {
        val body = matchOf(343, toll(0, "Sydney Harbour Tunnel"), toll(343, "Lane Cove Tunnel"))
        val result = TfnswTollCalculator("k", FakePost(200 to body)).lookup(route, departure) as TollLookup.Found
        assertEquals(listOf(TollCharge(listOf("Lane Cove Tunnel"), Money(343))), result.tolls)
    }

    @Test
    fun combinesTollsWhenSeparatePricesDontAddUp() {
        val body = matchOf(1_000, toll(343, "Lane Cove Tunnel"), toll(913, "M2 Motorway"))
        val result = TfnswTollCalculator("k", FakePost(200 to body)).lookup(route, departure) as TollLookup.Found
        assertEquals(listOf(TollCharge(listOf("Lane Cove Tunnel", "M2 Motorway"), Money(1_000))), result.tolls)
    }

    @Test
    fun acceptsUnwrappedMatch() {
        val unwrapped = """{"match":{"confidence":0.9,"minChargeInCents":0,"maxChargeInCents":0,"tollsCharged":[]}}"""
        assertEquals(TollLookup.NoTolls, TfnswTollCalculator("k", FakePost(200 to unwrapped)).lookup(route, departure))
    }

    @Test
    fun retriesWithLooserAccuracyWhenNotMatched() {
        val notFound = """{"ErrorDetails":{"Message":"Requested resource was not found"}}"""
        val http = FakePost(404 to notFound, 200 to laneCove)
        val result = TfnswTollCalculator("k", http).lookup(route, departure)
        assertEquals(TollLookup.Found(listOf(TollCharge(listOf("Lane Cove Tunnel"), Money(343)))), result)
        assertTrue(http.bodies[0].contains("\"accuracy\":15"))
        assertTrue(http.bodies[1].contains("\"accuracy\":30"))
    }

    @Test
    fun lowConfidenceIsNotTrusted() {
        val weak = laneCove.replace("0.975625", "0.3")
        val http = FakePost(200 to weak)
        val result = TfnswTollCalculator("k", http).lookup(route, departure)
        assertTrue(result is TollLookup.Failed)
        assertEquals(3, http.bodies.size)
    }

    @Test
    fun badKeyFailsWithoutRetry() {
        val http = FakePost(401 to """{"ErrorDetails":{"Message":"The calling application is unauthenticated."}}""")
        val result = TfnswTollCalculator("k", http).lookup(route, departure)
        assertEquals(TollLookup.Failed("The toll calculator rejected the API key"), result)
        assertEquals(1, http.bodies.size)
    }

    @Test
    fun networkErrorFails() {
        val http = JsonPost { _, _, _ -> throw IOException("timeout") }
        val result = TfnswTollCalculator("k", http).lookup(route, departure)
        assertTrue(result is TollLookup.Failed)
    }

    @Test
    fun tooFewPointsFailsWithoutCalling() {
        val http = FakePost(200 to laneCove)
        val result = TfnswTollCalculator("k", http).lookup(route.take(1), departure)
        assertTrue(result is TollLookup.Failed)
        assertTrue(http.bodies.isEmpty())
    }
}
