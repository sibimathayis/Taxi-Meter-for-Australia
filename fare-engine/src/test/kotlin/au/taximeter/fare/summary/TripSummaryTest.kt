package au.taximeter.fare.summary

import au.taximeter.fare.Money
import au.taximeter.fare.tariff.TariffLoader
import au.taximeter.fare.trip.CompletedTrip
import au.taximeter.fare.trip.LocationFix
import au.taximeter.fare.trip.TripMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

// NSW urban rates from tariffs/nsw.json: $5.17 flagfall, $2.61/km (first 12 km) by day,
// $3.10/km by night, $1.13/min waiting, $2.65 peak charge on Friday and Saturday nights,
// and the $1.32 NSW Government levy on every trip.
class TripSummaryTest {
    private val nsw = TariffLoader.forState("NSW")

    // 2026-12-01T10:00 Sydney, a Tuesday.
    private val tuesdayMorning = Instant.parse("2026-11-30T23:00:00Z")

    // 2026-12-04T23:00 Sydney, a Friday night.
    private val fridayNight = Instant.parse("2026-12-04T12:00:00Z")

    /** Runs a trip through the real meter: [km] on the road at speed, then [waitingSeconds] stopped. */
    private fun trip(start: Instant, km: Double, waitingSeconds: Long): CompletedTrip {
        val metresPerDegreeLat = 6_371_008.8 * Math.PI / 180
        val m = TripMeter(nsw, "urban")
        m.start(start, 0)
        val driveMillis = (km / 50.0 * 3_600_000).toLong() // at 50 km/h; the extra 0.5 m keeps float error from rounding a cent down
        m.onLocation(LocationFix(-33.8688, 151.2093, 5.0, 0))
        m.onLocation(LocationFix(-33.8688 + (km * 1000 + 0.5) / metresPerDegreeLat, 151.2093, 5.0, driveMillis))
        val end = driveMillis + waitingSeconds * 1000
        return m.stop(start.plusMillis(end), end)
    }

    @Test
    fun dayTripBreakdownAddsUpToMeteredFare() {
        val summary = TripSummary(trip(tuesdayMorning, km = 10.0, waitingSeconds = 120))

        assertEquals(
            listOf("Flagfall", "Distance", "Waiting time"),
            summary.meteredLines.map { it.label },
        )
        assertEquals(Money(517), summary.meteredLines[0].amount)
        assertEquals(Money(2_610), summary.meteredLines[1].amount) // 10 km at $2.61
        assertEquals("10.00 km", summary.meteredLines[1].detail)
        assertEquals(Money(226), summary.meteredLines[2].amount) // 2 min at $1.13
        assertEquals("2:00 min", summary.meteredLines[2].detail)
        assertEquals(Money(3_353), summary.meteredFare)
        assertEquals(listOf(SummaryLine("NSW Government levy", Money(132))), summary.levyLines)
        assertEquals(Money(3_353 + 132), summary.total)
        assertEquals("Urban, day rate", summary.tariff)
    }

    @Test
    fun fridayNightShowsPeakChargeAndNightRate() {
        val summary = TripSummary(trip(fridayNight, km = 4.0, waitingSeconds = 0))

        assertEquals(
            listOf("Flagfall", "Peak time hiring charge", "Distance", "Waiting time"),
            summary.meteredLines.map { it.label },
        )
        assertEquals(Money(265), summary.meteredLines[1].amount)
        assertEquals(Money(1_240), summary.meteredLines[2].amount) // 4 km at $3.10
        assertEquals(Money(517 + 265 + 1_240 + 132), summary.total)
        assertEquals("Urban, night rate", summary.tariff)
    }

    @Test
    fun extrasAreAddedToTheTotal() {
        val summary = TripSummary(trip(tuesdayMorning, km = 10.0, waitingSeconds = 120))
            .withExtra(Extra(ExtraKind.TOLL, Money(1_007), "Harbour Tunnel"))
            .withExtra(Extra(ExtraKind.BOOKING_FEE, Money(250)))

        assertEquals(listOf("Toll (Harbour Tunnel)", "Booking fee"), summary.extraLines.map { it.label })
        assertEquals(Money(1_257), summary.extrasTotal)
        assertEquals(Money(3_353 + 132 + 1_257), summary.total)
    }

    @Test
    fun removingAnExtraTakesItOffTheTotal() {
        val summary = TripSummary(trip(tuesdayMorning, km = 10.0, waitingSeconds = 120))
            .withExtra(Extra(ExtraKind.TOLL, Money(500)))
            .withExtra(Extra(ExtraKind.OTHER, Money(300), "Cleaning"))
            .withoutExtra(0)

        assertEquals(listOf("Other (Cleaning)"), summary.extraLines.map { it.label })
        assertEquals(Money(3_353 + 132 + 300), summary.total)
    }

    @Test
    fun levyIsChargedOnCountryTripsToo() {
        val m = TripMeter(nsw, "country")
        m.start(tuesdayMorning, 0)
        val summary = TripSummary(m.stop(tuesdayMorning, 0))
        assertEquals(listOf("NSW Government levy"), summary.levyLines.map { it.label })
        assertEquals(Money(529 + 132), summary.total)
    }

    @Test
    fun stateWithoutLevyHasNoLevyLines() {
        val trip = trip(tuesdayMorning, km = 1.0, waitingSeconds = 0).copy(levies = emptyList())
        val summary = TripSummary(trip)
        assertEquals(emptyList<SummaryLine>(), summary.levyLines)
        assertEquals(summary.meteredFare, summary.total)
    }

    @Test
    fun extraMustBePositiveAndBelowLimit() {
        assertThrows(IllegalArgumentException::class.java) { Extra(ExtraKind.TOLL, Money.ZERO) }
        assertThrows(IllegalArgumentException::class.java) { Extra(ExtraKind.TOLL, Money(100_000)) }
        Extra(ExtraKind.TOLL, Money(99_999)) // the limit itself is fine
    }

    @Test
    fun parsesDollarAmountsDriversType() {
        assertEquals(Money(1_200), parseDollars("12"))
        assertEquals(Money(1_250), parseDollars("12.5"))
        assertEquals(Money(1_250), parseDollars(" \$12.50 "))
        assertEquals(Money(1_200), parseDollars("12."))
        assertEquals(Money(50), parseDollars(".5"))
        assertEquals(Money(120_000), parseDollars("1,200.00"))
    }

    @Test
    fun rejectsAmountsThatAreNotDollars() {
        assertNull(parseDollars(""))
        assertNull(parseDollars("abc"))
        assertNull(parseDollars("-5"))
        assertNull(parseDollars("12.345"))
        assertNull(parseDollars("1e3"))
        assertNull(parseDollars("99999999999999999999999"))
    }
}
