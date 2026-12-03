package au.taximeter.app.meter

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
}
