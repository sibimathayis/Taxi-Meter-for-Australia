package au.taximeter.fare.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KmlParserTest {
    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/routes/$name")!!.readBytes()

    private fun kml(body: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
          <Document><name>Test</name>$body</Document>
        </kml>
    """.trimIndent().toByteArray()

    @Test
    fun readsLinesInOrderAndMarksTheTunnelPiece() {
        val route = KmlParser.parse(resource("sample-tunnel.kml"))
        assertEquals("Sample route with tunnel", route.name)
        assertEquals(61, route.points.size) // 0 to 6000 m every 100 m; Home and Work pins ignored
        assertEquals(1, route.tunnelCount)
        assertEquals(9, route.points.count { it.tunnel }) // 2100 to 2900 m
        assertFalse(route.points.first().tunnel)
        assertFalse(route.hasTimes)
    }

    @Test
    fun readsKmz() {
        val zipped = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("files/icon.png"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.putNextEntry(ZipEntry("doc.kml"))
                zip.write(resource("sample-tunnel.kml"))
            }
        }.toByteArray()
        val route = KmlParser.parse(zipped)
        assertEquals(61, route.points.size)
        assertEquals(1, route.tunnelCount)
    }

    @Test
    fun readsTrackTimes() {
        val route = KmlParser.parse(
            kml(
                """
                <Placemark><gx:Track>
                  <when>2026-12-03T08:00:00Z</when><when>2026-12-03T08:00:30Z</when>
                  <gx:coord>151.2 -33.95 0</gx:coord><gx:coord>151.2 -33.949 0</gx:coord>
                </gx:Track></Placemark>
                """,
            ),
        )
        assertTrue(route.hasTimes)
        assertEquals(Instant.parse("2026-12-03T08:00:30Z"), route.points[1].time)
        assertEquals(-33.949, route.points[1].latitude, 1e-9)
    }

    @Test
    fun tunnelPolygonMarksPointsInsideIt() {
        val route = KmlParser.parse(
            kml(
                """
                <Placemark><name>Route</name><LineString><coordinates>
                  151.2,-33.950 151.2,-33.949 151.2,-33.948 151.2,-33.947
                </coordinates></LineString></Placemark>
                <Placemark><name>Zone</name>
                  <ExtendedData><Data name="tunnel"><value>true</value></Data></ExtendedData>
                  <Polygon><outerBoundaryIs><LinearRing><coordinates>
                    151.19,-33.9495 151.21,-33.9495 151.21,-33.9475 151.19,-33.9475 151.19,-33.9495
                  </coordinates></LinearRing></outerBoundaryIs></Polygon>
                </Placemark>
                """,
            ),
        )
        assertEquals(listOf(false, true, true, false), route.points.map { it.tunnel })
    }

    @Test
    fun tunnelFolderMarksEverythingInIt() {
        val route = KmlParser.parse(
            kml(
                """
                <Placemark><LineString><coordinates>151.2,-33.950 151.2,-33.949</coordinates></LineString></Placemark>
                <Folder><name>Lane Cove Tunnel</name>
                  <Placemark><LineString><coordinates>151.2,-33.948 151.2,-33.947</coordinates></LineString></Placemark>
                </Folder>
                <Placemark><LineString><coordinates>151.2,-33.946</coordinates></LineString></Placemark>
                """,
            ),
        )
        assertEquals(listOf(false, false, true, true, false), route.points.map { it.tunnel })
    }

    @Test
    fun aRouteNamedAfterATunnelIsNotAllTunnel() {
        val route = KmlParser.parse(
            kml("""<Placemark><name>Home to Work via M8 tunnel</name><LineString><coordinates>151.2,-33.950 151.2,-33.949</coordinates></LineString></Placemark>"""),
        )
        assertEquals(0, route.tunnelCount)
    }

    @Test
    fun usesTimedPointsWhenThereAreNoLines() {
        val route = KmlParser.parse(
            kml(
                """
                <Placemark><TimeStamp><when>2026-12-03T08:01:00Z</when></TimeStamp><Point><coordinates>151.2,-33.949</coordinates></Point></Placemark>
                <Placemark><TimeStamp><when>2026-12-03T08:00:00Z</when></TimeStamp><Point><coordinates>151.2,-33.950</coordinates></Point></Placemark>
                """,
            ),
        )
        assertEquals(listOf(-33.950, -33.949), route.points.map { it.latitude })
    }

    @Test(expected = KmlException::class)
    fun rejectsAFileWithNoRoute() {
        KmlParser.parse(kml("""<Placemark><Point><coordinates>151.2,-33.95</coordinates></Point></Placemark>"""))
    }

    @Test(expected = KmlException::class)
    fun rejectsSomethingThatIsNotKml() {
        KmlParser.parse("hello".toByteArray())
    }

    @Test
    fun skipsBadCoordinates() {
        assertEquals(listOf(-33.95 to 151.2), KmlParser.parseCoordinates("151.2,-33.95,0 nonsense 200,10"))
        assertNull(KmlParser.parseCoordinates("").firstOrNull())
    }
}
