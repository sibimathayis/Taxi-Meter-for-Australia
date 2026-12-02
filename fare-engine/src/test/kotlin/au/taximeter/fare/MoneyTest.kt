package au.taximeter.fare

import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyTest {
    @Test
    fun addsCents() {
        assertEquals(Money(1_230), Money(1_000) + Money(230))
    }

    @Test
    fun formatsAsDollars() {
        assertEquals("$12.30", Money(1_230).toString())
        assertEquals("$0.05", Money(5).toString())
        assertEquals("-$1.00", Money(-100).toString())
    }
}
