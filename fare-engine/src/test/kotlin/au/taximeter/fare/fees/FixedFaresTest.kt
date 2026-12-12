package au.taximeter.fare.fees

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.receipt.Receipt
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.toll.RoutePoint
import au.taximeter.fare.trip.CompletedTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class FixedFaresTest {
    private val fares = FixedFares.bundled()
    private val sydCbd = fares.fares.single { it.id == "syd-cbd" }

    private val t1Rank = RoutePoint(-33.93646, 151.16458)
    private val domesticRank = RoutePoint(-33.93282, 151.17981)
    private val during = Instant.parse("2026-12-12T09:00:00Z")

    private val insideCbd = mapOf(
        "Town Hall" to RoutePoint(-33.8732, 151.2069),
        "Martin Place" to RoutePoint(-33.8679, 151.2110),
        "Circular Quay" to RoutePoint(-33.8611, 151.2108),
        "Barangaroo" to RoutePoint(-33.8615, 151.2018),
        "ICC Darling Harbour" to RoutePoint(-33.8745, 151.1995),
        "Central station" to RoutePoint(-33.8830, 151.2066),
        "Opera House" to RoutePoint(-33.8568, 151.2153),
        "Art Gallery" to RoutePoint(-33.8688, 151.2173),
        // Both sides of the boundary roads count: the east side of College Street.
        "College St east side" to RoutePoint(-33.8765, 151.2124),
    )
    private val outsideCbd = mapOf(
        "Pyrmont, The Star" to RoutePoint(-33.8680, 151.1945),
        "Surry Hills, Crown St" to RoutePoint(-33.8830, 151.2140),
        "Darlinghurst" to RoutePoint(-33.8790, 151.2185),
        "Kings Cross" to RoutePoint(-33.8738, 151.2225),
        "Redfern" to RoutePoint(-33.8917, 151.1987),
        "North Sydney" to RoutePoint(-33.8390, 151.2070),
        "Glebe" to RoutePoint(-33.8790, 151.1860),
        "Mascot" to RoutePoint(-33.9218, 151.1871),
    )

    @Test
    fun airportToCbdIsAFixedFare() {
        insideCbd.forEach { (place, point) ->
            assertEquals(place, sydCbd, fares.forTrip("NSW", listOf(t1Rank, point), during))
            assertEquals(place, sydCbd, fares.forTrip("NSW", listOf(domesticRank, point), during))
        }
        assertEquals(Money(6_000), sydCbd.amount(maxiTaxi = false))
        assertEquals(Money(8_000), sydCbd.amount(maxiTaxi = true))
    }

    @Test
    fun outsideTheCbdIsMetered() {
        outsideCbd.forEach { (place, point) -> assertNull(place, fares.forTrip("NSW", listOf(t1Rank, point), during)) }
    }

    @Test
    fun onlyFromTheAirport() {
        assertNull(fares.forTrip("NSW", listOf(insideCbd.getValue("Central station"), insideCbd.getValue("Town Hall")), during))
        assertNull(fares.forTrip("NSW", listOf(insideCbd.getValue("Town Hall"), t1Rank), during))
        assertNull(fares.forTrip("VIC", listOf(t1Rank, insideCbd.getValue("Town Hall")), during))
    }

    @Test
    fun onlyDuringTheTrial() {
        val route = listOf(t1Rank, insideCbd.getValue("Town Hall"))
        // 3 November 2025 to 2 May 2027, Sydney time.
        assertNull(fares.forTrip("NSW", route, Instant.parse("2025-11-02T12:59:00Z")))
        assertEquals(sydCbd, fares.forTrip("NSW", route, Instant.parse("2025-11-02T13:00:00Z")))
        assertEquals(sydCbd, fares.forTrip("NSW", route, Instant.parse("2027-05-02T13:59:00Z")))
        assertNull(fares.forTrip("NSW", route, Instant.parse("2027-05-02T14:00:00Z")))
    }

    @Test
    fun offeredFromTheRankDuringTheTrip() {
        assertEquals(sydCbd, fares.offeredFrom("NSW", t1Rank, during))
        assertNull(fares.offeredFrom("NSW", insideCbd.getValue("Town Hall"), during))
    }

    @Test
    fun polygonEdgeBuffer() {
        val square = FareAreaPolygon(
            listOf(RoutePoint(0.0, 0.0), RoutePoint(0.0, 0.01), RoutePoint(0.01, 0.01), RoutePoint(0.01, 0.0)),
            edgeMetres = 40.0,
        )
        assertTrue(square.contains(RoutePoint(0.005, 0.005)))
        assertTrue(square.contains(RoutePoint(0.005, 0.0103))) // about 33 m outside the edge
        assertFalse(square.contains(RoutePoint(0.005, 0.0106))) // about 67 m outside
    }

    private val trip = CompletedTrip(
        startedAt = during,
        endedAt = during.plusSeconds(1_500),
        areaName = "Urban",
        fare = Fare(Money(517), emptyList(), Money(2_900), Money(400), "day"),
        distanceKm = 11.0,
        chargedDistanceKm = 11.0,
        waitingSeconds = 300.0,
        meteredMillis = 1_500_000,
        route = listOf(t1Rank, RoutePoint(-33.8732, 151.2069)),
        levies = listOf(Charge("NSW Government levy", Money(132))),
    )

    @Test
    fun fixedFareReplacesMeterLeviesTollsAndAirportFee() {
        val metered = TripSummary(trip)
            .withAirportFees(AirportFees.bundled().forTrip("NSW", trip.route))
            .withExtra(Extra(ExtraKind.TOLL, Money(450), "Eastern Distributor"))
            .withExtra(Extra(ExtraKind.OTHER, Money(5_000), "Cleaning"))
        val fixed = metered.withFixedFare(sydCbd)
        assertEquals(listOf("Other (Cleaning)"), fixed.extraLines.map { it.label })
        assertEquals(Money(6_000 + 5_000), fixed.total)
        assertEquals(Money(8_000 + 5_000), fixed.withFixedFare(sydCbd, maxiTaxi = true).total)
        assertEquals("Sydney Airport fixed fare (maxi-taxi)", fixed.withFixedFare(sydCbd, maxiTaxi = true).fixedFare!!.label)
        assertEquals(Money(517 + 2_900 + 400 + 132 + 5_000), fixed.withoutFixedFare().total)
    }

    @Test
    fun historyAndReceiptShowOnlyTheFixedFare() {
        val summary = TripSummary(trip).withFixedFare(sydCbd)
        val record = TripRecord.from(summary, "NSW · Urban")
        assertEquals(listOf(RecordLine(LineKind.FIXED_FARE, "Sydney Airport fixed fare", 6_000)), record.lines)
        assertEquals(Money(6_000), record.total)
        val text = Receipt.of(record, zone = ZoneId.of("Australia/Sydney")).text
        assertTrue(text, text.lines().any { it.startsWith("Sydney Airport fixed fare") && it.endsWith("$60.00") })
        assertFalse(text, text.contains("Flagfall"))
        // Old history files without fixed fares still load.
        assertEquals(record, au.taximeter.fare.history.TripHistory.fromJson(au.taximeter.fare.history.TripHistory(listOf(record)).toJson()).trips.single())
    }
}
