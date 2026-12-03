package au.taximeter.app.meter

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun elapsed() {
        assertEquals("0:00:00", formatElapsed(0))
        assertEquals("0:00:00", formatElapsed(999))
        assertEquals("0:07:05", formatElapsed(425_000))
        assertEquals("1:00:01", formatElapsed(3_601_000))
        assertEquals("0:00:00", formatElapsed(-5))
    }

    @Test
    fun km() {
        assertEquals("0.00 km", formatKm(0.0))
        assertEquals("3.47 km", formatKm(3.4699))
        assertEquals("12.50 km", formatKm(12.5))
    }

    @Test
    fun version() {
        assertEquals("v0.1.0 (1) · a1b2c3d", formatVersion("0.1.0", 1, "a1b2c3d"))
        assertEquals("v0.1.0 (1)", formatVersion("0.1.0", 1, ""))
    }
}
