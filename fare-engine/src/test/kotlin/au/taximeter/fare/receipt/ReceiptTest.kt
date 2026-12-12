package au.taximeter.fare.receipt

import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ReceiptTest {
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

    @Test
    fun plainRecordListsEveryLineAndTheTotal() {
        val r = Receipt.of(trip, zone = sydney)
        assertEquals("Taxi trip record, Sat 12 Dec 2026, \$39.35", r.subject)
        val expected = """
            Taxi trip record

            Date: Sat 12 Dec 2026
            Time: 8:30 pm to 8:45 pm
            Fare area: NSW · Urban
            Tariff: Urban, day rate
            Distance: 10.00 km

            Fare calculated by Taxi Meter
            Flagfall                   ${'$'}5.17
            Distance (10.00 km)       ${'$'}26.10
            Waiting time (2:00 min)    ${'$'}2.26
            NSW Government levy        ${'$'}1.32
            Toll (Harbour Tunnel)      ${'$'}4.50
            --------------------------------
            Total                     ${'$'}39.35

            Trip no. 1765531800000
        """.trimIndent()
        assertEquals(expected, r.text)
        assertFalse(r.text.contains("Charged"))
    }

    @Test
    fun withPassengerNotesItShowsTheTaxiAndWhatWasCharged() {
        val notes = PassengerNotes(taxiPlate = "T1234", company = "Silver Taxis", driver = " ", chargedCents = 4500)
        val r = Receipt.of(trip, notes, sydney)
        assertTrue(r.text.startsWith("Taxi trip record\nTaxi T1234\nCompany Silver Taxis\n\n"))
        assertTrue(r.text.contains("Charged by driver         \$45.00\nCharged \$5.65 more than calculated\n"))
        assertEquals("Taxi trip record, Sat 12 Dec 2026, charged \$45.00, calculated \$39.35", r.subject)
    }

    @Test
    fun differenceWording() {
        assertEquals("Charged \$1.00 less than calculated", Receipt.differenceText(Money(900), Money(1000)))
        assertEquals("Charged the calculated fare", Receipt.differenceText(Money(1000), Money(1000)))
    }
}
