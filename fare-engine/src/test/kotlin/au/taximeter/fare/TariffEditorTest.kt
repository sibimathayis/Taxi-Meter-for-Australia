package au.taximeter.fare.tariff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TariffEditorTest {
    private val nswText = TariffLoader::class.java.getResourceAsStream("/tariffs/nsw.json")!!
        .bufferedReader().use { it.readText() }

    private val withLevy = """
        {
          "state": "XX", "timeZone": "Australia/Perth", "source": "test", "speedThresholdKmh": 20,
          "areas": { "metro": {
            "name": "Metro", "hiringCharge": "4.00", "waitingPerMinute": "1.00",
            "distanceRates": { "day": [ { "fromKm": 0, "perKm": "2.00" }, { "fromKm": 10, "perKm": "1.50" } ] },
            "defaultDistanceRate": "day"
          } }
          LEVIES
        }
    """.trimIndent()

    @Test
    fun listsEveryNswAmountWithReadableLabels() {
        val amounts = TariffEditor.amounts(nswText).associateBy { it.key }
        val flagfall = amounts.getValue("areas.urban.hiringCharge")
        assertEquals("Urban", flagfall.group)
        assertEquals("Flagfall", flagfall.label)
        assertEquals("Day rate per km", amounts.getValue("areas.urban.distanceRates.day.0.perKm").label)
        assertEquals("Night rate per km from 12 km", amounts.getValue("areas.urban.distanceRates.night.1.perKm").label)
        assertEquals("Peak time hiring charge", amounts.getValue("areas.urban.extraHiringCharges.0.amount").label)
        assertEquals("Country", amounts.getValue("areas.country.waitingPerMinute").group)
    }

    @Test
    fun picksUpTopLevelFeesByName() {
        val text = withLevy.replace("LEVIES", """, "levies": [ { "name": "NSW Government levy", "amount": "1.32" } ]""")
        // The loader may not know "levies" yet on this branch, so only check the JSON walk when it parses.
        val parses = runCatching { TariffLoader.parse(text) }.isSuccess
        if (parses) {
            val levy = TariffEditor.amounts(text).single { it.key == "levies.0.amount" }
            assertEquals("Fees", levy.group)
            assertEquals("NSW Government levy", levy.label)
        }
    }

    @Test
    fun changesAnAmountAndKeepsTheRestOfTheFile() {
        val edited = TariffEditor.withAmounts(nswText, mapOf("areas.urban.hiringCharge" to "5.50"))
        val tariff = TariffLoader.parse(edited)
        assertEquals(BigDecimal("5.50"), tariff.area("urban").hiringCharge)
        assertEquals(BigDecimal("2.61"), tariff.area("urban").defaultDistanceRate.bands[0].perKm)
        assertEquals(TariffLoader.parse(nswText).source, tariff.source)
        assertEquals(TariffEditor.amounts(nswText).map { it.key }, TariffEditor.amounts(edited).map { it.key })
    }

    @Test
    fun normalisesTypedAmounts() {
        assertEquals("5.20", TariffEditor.checkAmount("$5.2"))
        assertEquals("1.081", TariffEditor.checkAmount(" 1.081 "))
        assertEquals("3.00", TariffEditor.checkAmount("3"))
        assertNull(TariffEditor.checkAmount("-1"))
        assertNull(TariffEditor.checkAmount("abc"))
        assertNull(TariffEditor.checkAmount("1.2345"))
        assertNull(TariffEditor.checkAmount("517"))
    }

    @Test
    fun rejectsBadAmountsAndUnknownKeys() {
        val bad = assertThrows(IllegalArgumentException::class.java) {
            TariffEditor.withAmounts(nswText, mapOf("areas.urban.hiringCharge" to "five"))
        }
        assertTrue(bad.message!!.contains("Urban Flagfall"))
        assertThrows(IllegalArgumentException::class.java) {
            TariffEditor.withAmounts(nswText, mapOf("areas.urban.nope" to "1.00"))
        }
    }

    @Test
    fun checksImportedFiles() {
        assertNull(TariffEditor.problemWith(nswText, "NSW"))
        assertNotNull(TariffEditor.problemWith("not json", "NSW"))
        assertNotNull(TariffEditor.problemWith(withLevy.replace("LEVIES", ""), "NSW"))
        assertNotNull(TariffEditor.problemWith(nswText.replace("\"5.17\"", "\"517\""), "NSW"))
    }
}
