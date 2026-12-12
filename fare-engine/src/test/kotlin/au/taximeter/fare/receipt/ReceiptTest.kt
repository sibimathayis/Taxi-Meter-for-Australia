package au.taximeter.fare.receipt

import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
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
    fun plainReceiptListsEveryLineAndTheTotal() {
        val r = Receipt.of(trip, zone = sydney)
        assertEquals("Taxi receipt, Sat 12 Dec 2026, \$39.35", r.subject)
        val expected = """
            Taxi receipt

            Date: Sat 12 Dec 2026
            Time: 8:30 pm to 8:45 pm
            Fare area: NSW · Urban
            Tariff: Urban, day rate
            Distance: 10.00 km

            Flagfall                   ${'$'}5.17
            Distance (10.00 km)       ${'$'}26.10
            Waiting time (2:00 min)    ${'$'}2.26
            NSW Government levy        ${'$'}1.32
            Toll (Harbour Tunnel)      ${'$'}4.50
            --------------------------------
            Total                     ${'$'}39.35

            Receipt no. 1765531800000
        """.trimIndent()
        assertEquals(expected, r.text)
        assertFalse(r.text.contains("GST"))
    }

    @Test
    fun withAnAbnItIsATaxInvoiceShowingGst() {
        val r = Receipt.of(trip, ReceiptDetails("Sibi's Taxis", "12 345 678 901", "T1234", " "), sydney)
        assertTrue(r.text.startsWith("Tax invoice\nSibi's Taxis\nABN 12 345 678 901\nTaxi T1234\n\n"))
        assertTrue(r.text.contains("Total includes GST of \$3.58"))
        assertTrue(r.subject.startsWith("Tax invoice"))
    }

    @Test
    fun gstIsOneEleventh() {
        assertEquals(Money(300), Receipt.gstIncluded(Money(3300)))
        assertEquals(Money(358), Receipt.gstIncluded(Money(3935)))
    }
}
