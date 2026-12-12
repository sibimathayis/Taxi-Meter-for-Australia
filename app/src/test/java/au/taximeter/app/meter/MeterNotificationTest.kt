package au.taximeter.app.meter

import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripState
import org.junit.Assert.assertEquals
import org.junit.Test

class MeterNotificationTest {
    private val fare = Fare(Money(517), emptyList(), Money(2_610), Money(226), "day")
    private val levy = listOf(Charge("NSW Government levy", Money(132)))

    private fun state(trip: TripState, gpsLost: Boolean = false) =
        MeterUiState(MeterReading(trip, fare, 10.0, 900_000, 5.0, gpsLost, levy))

    @Test
    fun runningShowsFareWithLevyAndDistance() {
        assertEquals("Meter running · $34.85 · 10.00 km", meterNotificationText(state(TripState.RUNNING)))
    }

    @Test
    fun pausedAndNoGpsAreShown() {
        assertEquals("Meter paused · $34.85 · 10.00 km", meterNotificationText(state(TripState.PAUSED)))
        assertEquals("Meter running (no GPS) · $34.85 · 10.00 km", meterNotificationText(state(TripState.RUNNING, gpsLost = true)))
    }

    @Test
    fun beforeAFareThereIsNoAmount() {
        assertEquals("Meter running", meterNotificationText(MeterUiState(MeterReading(TripState.RUNNING, null, 0.0, 0, null))))
    }
}
