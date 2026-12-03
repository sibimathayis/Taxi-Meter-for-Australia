package au.taximeter.fare.toll

import org.junit.Assert.assertEquals
import org.junit.Test

class PolylineTest {
    @Test
    fun encodesGoogleExample() {
        // The worked example from Google's polyline algorithm page.
        val points = listOf(RoutePoint(38.5, -120.2), RoutePoint(40.7, -120.95), RoutePoint(43.252, -126.453))
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", Polyline.encode(points))
    }

    @Test
    fun thinDropsClosePointsButKeepsEnds() {
        val metresPerDegree = 6_371_008.8 * Math.PI / 180
        // Points 10 m apart along a line: keep one every 30 m, plus the first and last.
        val points = (0..10).map { RoutePoint(-33.8 + it * 10 / metresPerDegree, 151.2) }
        val thinned = Polyline.thin(points, minSpacingMetres = 25.0)
        assertEquals(points.first(), thinned.first())
        assertEquals(points.last(), thinned.last())
        assertEquals(listOf(0, 3, 6, 9, 10).map { points[it] }, thinned)
    }
}
