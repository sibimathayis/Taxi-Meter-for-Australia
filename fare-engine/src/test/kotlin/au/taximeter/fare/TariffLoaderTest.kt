package au.taximeter.fare.tariff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class TariffLoaderTest {
    private val minimal = """
        {
          "state": "XX", "timeZone": "Australia/Perth", "source": "test", "speedThresholdKmh": 20,
          "areas": { "metro": {
            "name": "Metro", "hiringCharge": "4.00", "waitingPerMinute": "1.00",
            "distanceRates": { "day": [ { "fromKm": 0, "perKm": "2.00" } ] },
            "defaultDistanceRate": "RATE"
          } }
        }
    """.trimIndent()

    @Test
    fun loadsBundledNswTariff() {
        val nsw = TariffLoader.forState("nsw")
        assertEquals("NSW", nsw.state)
        assertEquals(setOf("urban", "country"), nsw.areas.keys)
        assertEquals(26, nsw.speedThresholdKmh)
        assertEquals(listOf("NSW Government levy"), nsw.levies.map { it.name })
        assertEquals(java.math.BigDecimal("1.32"), nsw.levies.single().amount)
    }

    @Test
    fun parsesAnotherStateFromJson() {
        val tariff = TariffLoader.parse(minimal.replace("RATE", "day"))
        assertEquals("Metro", tariff.area("metro").name)
        assertTrue(tariff.levies.isEmpty()) // levies are optional
    }

    @Test
    fun rejectsNegativeLevy() {
        val json = minimal.replace("RATE", "day")
            .replace("\"speedThresholdKmh\": 20,", "\"speedThresholdKmh\": 20, \"levies\": [ { \"name\": \"L\", \"amount\": \"-1\" } ],")
        assertThrows(IllegalArgumentException::class.java) { TariffLoader.parse(json) }
    }

    @Test
    fun rejectsUnknownDistanceRate() {
        assertThrows(IllegalArgumentException::class.java) { TariffLoader.parse(minimal.replace("RATE", "night")) }
    }

    @Test
    fun rejectsUnknownState() {
        assertThrows(IllegalArgumentException::class.java) { TariffLoader.forState("ZZ") }
    }

    @Test
    fun rejectsUnknownArea() {
        assertThrows(IllegalArgumentException::class.java) { TariffLoader.forState("NSW").area("airport") }
    }

    @Test
    fun overnightWindowCoversBothSidesOfMidnight() {
        val window = TimeWindow(
            setOf(java.time.DayOfWeek.FRIDAY), onPublicHolidays = false, onDayBeforePublicHoliday = false,
            from = java.time.LocalTime.of(22, 0), to = java.time.LocalTime.of(6, 0),
        )
        val none = PublicHolidayCalendar.NONE
        assertTrue(window.contains(LocalDateTime.parse("2026-12-04T22:00"), none)) // Fri
        assertTrue(window.contains(LocalDateTime.parse("2026-12-05T03:00"), none)) // Sat early
        assertFalse(window.contains(LocalDateTime.parse("2026-12-04T03:00"), none)) // Fri early = Thu night
        assertFalse(window.contains(LocalDateTime.parse("2026-12-05T22:00"), none)) // Sat night
    }
}
