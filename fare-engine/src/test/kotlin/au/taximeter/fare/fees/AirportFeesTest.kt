package au.taximeter.fare.fees

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.receipt.Receipt
import au.taximeter.fare.replay.KmlParser
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.toll.RoutePoint
import au.taximeter.fare.trip.CompletedTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AirportFeesTest {
    private val fees = AirportFees.bundled()

    private val sydneyT1 = RoutePoint(-33.9355, 151.1662)
    private val sydneyDomestic = RoutePoint(-33.9338, 151.1795)
    private val sydneyCbd = RoutePoint(-33.8688, 151.2093)
    private val mascotStation = RoutePoint(-33.9218, 151.1871)

    private fun ids(state: String, vararg points: RoutePoint) = fees.forTrip(state, points.toList()).map { it.id }

    @Test
    fun everyStateWithAPublishedFeeHasOne() {
        assertEquals(setOf("NSW", "VIC", "QLD", "SA", "WA", "ACT", "TAS"), fees.fees.map { it.state }.toSet())
        assertEquals(Money(545), fees.fees.single { it.id == "syd" }.amount)
        assertTrue(fees.fees.all { it.source.contains("https://") })
    }

    @Test
    fun pickUpAtSydneyAirportPaysTheFee() {
        assertEquals(listOf("syd"), ids("NSW", sydneyT1, sydneyCbd))
        assertEquals(listOf("syd"), ids("NSW", sydneyDomestic, sydneyCbd))
    }

    @Test
    fun dropOffAtSydneyAirportIsFree() {
        assertEquals(emptyList<String>(), ids("NSW", sydneyCbd, sydneyT1))
    }

    @Test
    fun nearbyButOutsideTheAirportIsNotCharged() {
        assertEquals(emptyList<String>(), ids("NSW", mascotStation, sydneyCbd))
    }

    @Test
    fun feesOnlyApplyInTheChosenState() {
        assertEquals(emptyList<String>(), ids("VIC", sydneyT1, sydneyCbd))
    }

    @Test
    fun hobartChargesPickUpAndDropOffOnceEach() {
        val hobartAirport = RoutePoint(-42.8366, 147.5100)
        val hobartCbd = RoutePoint(-42.8821, 147.3272)
        assertEquals(listOf("hba"), ids("TAS", hobartCbd, hobartAirport))
        assertEquals(listOf("hba"), ids("TAS", hobartAirport, hobartCbd))
        assertEquals(listOf("hba"), ids("TAS", hobartAirport, hobartAirport))
    }

    @Test
    fun capitalCityAirportPickUps() {
        val cities = mapOf(
            "VIC" to RoutePoint(-37.8136, 144.9631),
            "QLD" to RoutePoint(-27.4698, 153.0251),
            "SA" to RoutePoint(-34.9285, 138.6007),
            "WA" to RoutePoint(-31.9523, 115.8613),
            "ACT" to RoutePoint(-35.2809, 149.1300),
        )
        val airports = mapOf(
            "mel" to ("VIC" to RoutePoint(-37.6690, 144.8410)),
            "bne" to ("QLD" to RoutePoint(-27.4030, 153.1090)),
            "adl" to ("SA" to RoutePoint(-34.9450, 138.5306)),
            "per" to ("WA" to RoutePoint(-31.9440, 115.9748)),
            "cbr" to ("ACT" to RoutePoint(-35.3069, 149.1950)),
        )
        airports.forEach { (id, at) ->
            val (state, airport) = at
            assertEquals(id, listOf(id), ids(state, airport, cities.getValue(state)))
            assertEquals(id, emptyList<String>(), ids(state, cities.getValue(state), cities.getValue(state)))
        }
    }

    @Test
    fun homeToWorkRoutePaysNoAirportFee() {
        val route = KmlParser.parse(javaClass.getResourceAsStream("/routes/home-to-work.kml")!!.readBytes())
        val points = route.points.map { RoutePoint(it.latitude, it.longitude) }
        assertEquals(emptyList<AirportFee>(), fees.forTrip("NSW", points))
    }

    @Test
    fun emptyRoutePaysNothing() {
        assertEquals(emptyList<AirportFee>(), fees.forTrip("NSW", emptyList()))
    }

    @Test
    fun feeIsItsOwnLineOnSummaryHistoryAndReceipt() {
        val trip = CompletedTrip(
            startedAt = Instant.parse("2026-12-12T09:00:00Z"),
            endedAt = Instant.parse("2026-12-12T09:20:00Z"),
            areaName = "Urban",
            fare = Fare(Money(517), emptyList(), Money(2_610), Money(226), "day"),
            distanceKm = 10.0,
            chargedDistanceKm = 10.0,
            waitingSeconds = 120.0,
            meteredMillis = 1_200_000,
            route = listOf(sydneyT1, sydneyCbd),
            levies = listOf(Charge("NSW Government levy", Money(132))),
        )
        val summary = TripSummary(trip).withAirportFees(fees.forTrip("NSW", trip.route))
        assertEquals(listOf("Airport fee (Sydney Airport)"), summary.extraLines.map { it.label })
        assertEquals(Money(517 + 2_610 + 226 + 132 + 545), summary.total)
        assertEquals(Money(517 + 2_610 + 226 + 132), summary.withoutExtra(0).total)

        val record = TripRecord.from(summary, "NSW · Urban")
        assertEquals(listOf(RecordLine(LineKind.EXTRA, "Airport fee (Sydney Airport)", 545)), record.extraLines)

        val receipt = Receipt.of(record, zone = ZoneId.of("Australia/Sydney"))
        assertTrue(receipt.text, receipt.text.lines().any { it.startsWith("Airport fee (Sydney Airport)") && it.endsWith("$5.45") })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAFeeWithNoZones() {
        AirportFees.parse(
            """{ "fees": [ { "id": "x", "state": "NSW", "airport": "X", "amount": "1.00", "pickUp": true,
               "dropOff": false, "zones": [], "source": "s" } ] }""",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFractionalCents() {
        AirportFees.parse(
            """{ "fees": [ { "id": "x", "state": "NSW", "airport": "X", "amount": "1.005", "pickUp": true,
               "dropOff": false, "zones": [ { "name": "z", "latitude": 0, "longitude": 0, "radiusMetres": 10 } ], "source": "s" } ] }""",
        )
    }
}
