package au.taximeter.fare.report

import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.route.Leg
import au.taximeter.fare.route.TrackPoint
import au.taximeter.fare.route.TripRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class FareReportTest {
    private val sydney = ZoneId.of("Australia/Sydney")
    private val trip = TripRecord(
        id = 1765531800000,
        startedAt = "2026-12-12T09:30:00Z", // 8:30 pm in Sydney
        endedAt = "2026-12-12T09:45:00Z",
        region = "NSW · Urban",
        tariff = "Urban, day rate",
        distanceKm = 10.0,
        meteredMillis = 900_000,
        lines = listOf(
            RecordLine(LineKind.METERED, "Flagfall", 517),
            RecordLine(LineKind.METERED, "Distance", 2610, "10.00 km"),
            RecordLine(LineKind.METERED, "Waiting time", 226, "2:00 min"),
            RecordLine(LineKind.LEVY, "NSW Government levy", 132),
            RecordLine(LineKind.EXTRA, "Toll (Harbour Tunnel)", 450),
        ),
        totalCents = 3935,
    )
    private val route = TripRoute(
        trip.id, trip.startedAt,
        listOf(
            TrackPoint(-33.86880, 151.20930, 0, Leg.START),
            TrackPoint(-33.86000, 151.21000, 60_000, Leg.DISTANCE),
            TrackPoint(-33.86000, 151.21000, 180_000, Leg.WAITING, 120_000),
            TrackPoint(-33.85000, 151.21500, 900_000, Leg.DISTANCE),
        ),
        waitingCentsPerMinute = 113.0,
    )

    @Test
    fun checkAllowsForGpsDifferences() {
        assertEquals(Money(197), FareCheck(Money(3935), null).tolerance) // 5% of $39.35
        assertEquals(Money(100), FareCheck(Money(1000), null).tolerance) // at least $1
        assertEquals(Verdict.NOT_ENTERED, FareCheck(Money(3935), null).verdict)
        assertEquals(Verdict.AS_EXPECTED, FareCheck(Money(3935), Money(4132)).verdict)
        assertEquals(Verdict.OVERCHARGED, FareCheck(Money(3935), Money(4133)).verdict)
        assertEquals(Verdict.UNDERCHARGED, FareCheck(Money(3935), Money(3700)).verdict)
        assertEquals(14L, FareCheck(Money(3935), Money(4500)).percent)
    }

    @Test
    fun overchargeReportHasWhatTheNswFormAsksFor() {
        val notes = PassengerNotes("T1234", "Silver Taxis", "D5678", 4500, "1.jpg")
        val r = FareReport.build(
            trip, notes, route, sydney, Instant.parse("2026-12-12T10:00:00Z"),
            pickUpAddress = "1 George St, Sydney", issues = setOf(ReportIssue.SET_FARE), description = "Asked for \$45 at the start.",
        )
        val text = r.toText()
        assertEquals(Verdict.OVERCHARGED, r.check.verdict)
        assertEquals("NSW", r.channel.state)
        assertTrue(text, text.contains("Charged \$45.00, which is \$5.65 (14%) more than the \$39.35 this app calculated."))
        listOf(
            "Fare charged by the driver: \$45.00",
            "Difference: +\$5.65 (14%)",
            "Date: Saturday 12 December 2026",
            "Pick-up time: 8:30 pm",
            "Drop-off time: 8:45 pm",
            "Pick-up: 1 George St, Sydney (-33.86880, 151.20930)",
            "Destination: -33.85000, 151.21500",
            "Number plate: T1234",
            "Company: Silver Taxis",
            "Driver: D5678",
            "- The driver asked for a set price instead of using the meter",
            "Asked for \$45 at the start.",
            "Toll (Harbour Tunnel): \$4.50",
            "Charged as waiting time: 2 min",
            "- 8:31 pm for 2 min, about \$2.26",
            "Taxi Fare Hotline (24 hours): 1800 500 410",
            "[Photo of the driver's receipt]",
        ).forEach { assertTrue("missing: $it\n$text", text.contains(it)) }
        assertEquals("Taxi fare report, 12 Dec 2026, charged \$45.00, calculated \$39.35", r.subject)
    }

    @Test
    fun reportWithoutChargeOrRouteStillWorks() {
        val r = FareReport.build(trip.copy(region = "QLD · Brisbane"), PassengerNotes(), null, sydney, Instant.parse("2026-12-12T10:00:00Z"))
        val text = r.toText()
        assertTrue(text.contains("The fare charged wasn't entered."))
        assertTrue(text.contains("Number plate: Not entered"))
        assertFalse(text.contains("[Route map]"))
        assertFalse(text.contains("What happened"))
        assertEquals("QLD", r.channel.state)
        assertTrue(text.contains("13 12 30"))
    }

    @Test
    fun everyStateHasAChannel() {
        listOf("NSW", "VIC", "QLD", "SA", "WA", "TAS", "ACT", "NT").forEach {
            val c = ComplaintChannels.forState(it)
            assertEquals(it, c.state)
            assertTrue(c.steps.isNotEmpty())
            assertTrue(c.phone != null || c.url != null || c.email != null)
        }
        assertEquals("NSW", ComplaintChannels.forState("XX").state)
    }
}
