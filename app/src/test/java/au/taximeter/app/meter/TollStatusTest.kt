package au.taximeter.app.meter

import au.taximeter.fare.Money
import au.taximeter.fare.toll.TollCharge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TollStatusTest {
    @Test
    fun noLineWhenLookupIsOff() {
        assertNull(TollStatus.Off.message())
    }

    @Test
    fun failureTellsDriverToAddTollByHand() {
        assertEquals(
            "Couldn't work out tolls: no signal. Add any toll by hand.",
            TollStatus.Failed("no signal").message(),
        )
    }

    @Test
    fun severalTollsAskDriverToRemoveAnyWrongOne() {
        assertEquals(
            "2 tolls added automatically from the route (TfNSW estimate). Remove any that are wrong.",
            TollStatus.Added(listOf("Lane Cove Tunnel", "M2 Motorway"), 2).message(),
        )
    }

    @Test
    fun reviewTotalsEveryToll() {
        val review = TollStatus.Review(
            listOf(TollCharge(listOf("Sydney Harbour Tunnel"), Money(450)), TollCharge(listOf("Eastern Distributor"), Money(946))),
        )
        assertEquals(Money(1396), review.total)
    }

    @Test
    fun skippedTollsTellDriverToAddByHand() {
        assertEquals("Tolls not added. Add any toll by hand.", TollStatus.Skipped.message())
    }
}
