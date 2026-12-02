package au.taximeter.app

import au.taximeter.fare.Money
import org.junit.Assert.assertEquals
import org.junit.Test

/** Example local unit test, run on the JVM with `./gradlew test`. */
class ExampleUnitTest {
    @Test
    fun appCanUseFareEngine() {
        assertEquals("$0.00", Money.ZERO.toString())
    }
}
