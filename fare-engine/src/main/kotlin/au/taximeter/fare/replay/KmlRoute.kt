package au.taximeter.fare.replay

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** One point of a test route read from a KML or KMZ file. */
data class ReplayPoint(
    val latitude: Double,
    val longitude: Double,
    /** True if the point is in a tunnel, where replay sends no GPS positions. */
    val tunnel: Boolean = false,
    /** When the point was recorded, if the file says. */
    val time: Instant? = null,
)

/** A route read from a KML or KMZ file, ready to replay as GPS. */
data class KmlRoute(val name: String, val points: List<ReplayPoint>) {
    val hasTimes: Boolean get() = points.count { it.time != null } >= 2
    val tunnelCount: Int get() = points.indices.count { i -> points[i].tunnel && (i == 0 || !points[i - 1].tunnel) }
}

class KmlException(message: String) : Exception(message)

/**
 * Reads a driving route from KML (Google Earth, Google My Maps, Google Maps Timeline exports) or
 * KMZ (zipped KML).
 *
 * The route is every line in the file in document order: `LineString`, `gx:Track` (with its
 * `when` times) and those inside `MultiGeometry` / `gx:MultiTrack`. If the file has no lines,
 * `Point` placemarks with a `TimeStamp` are used in time order, as in a location history export.
 * Other points, such as Home and Work pins, are ignored.
 *
 * Tunnels, where replay drops GPS, can be marked in two ways:
 * - a line placemark, or a folder of them, whose name contains "tunnel", or which has
 *   `<ExtendedData><Data name="tunnel"><value>true</value></Data></ExtendedData>`; the route is
 *   then split into pieces in order, for example "Home to M8", "M8 tunnel", "M8 to Work";
 * - a polygon placemark marked the same way, drawn over the tunnel: route points inside it are in
 *   the tunnel, so the route itself can stay in one piece.
 */
object KmlParser {
    /** Reads KML or KMZ; a KMZ is recognised by its zip header, whatever the file is called. */
    fun parse(bytes: ByteArray, fallbackName: String = "Route"): KmlRoute {
        val kml = if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            unzipKml(bytes)
        } else {
            bytes
        }
        return parseKml(ByteArrayInputStream(kml), fallbackName)
    }

    private fun unzipKml(bytes: ByteArray): ByteArray {
        // A KMZ holds one main KML, usually doc.kml, plus any images. Take doc.kml, else the first .kml.
        var first: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.endsWith(".kml", ignoreCase = true)) continue
                val data = zip.readBytes()
                if (entry.name.substringAfterLast('/').equals("doc.kml", ignoreCase = true)) return data
                if (first == null) first = data
            }
        }
        return first ?: throw KmlException("The KMZ file has no KML inside it")
    }

    private fun parseKml(input: InputStream, fallbackName: String): KmlRoute {
        val doc = try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            // Never fetch anything a file points at.
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.isExpandEntityReferences = false }
            factory.newDocumentBuilder().parse(input)
        } catch (e: Exception) {
            throw KmlException("Not a readable KML file: ${e.message}")
        }
        val pieces = mutableListOf<List<ReplayPoint>>()
        val timedPoints = mutableListOf<ReplayPoint>()
        val tunnelZones = mutableListOf<List<Pair<Double, Double>>>()
        walk(doc.documentElement, inTunnel = false, pieces, timedPoints, tunnelZones)

        var points = pieces.flatten().ifEmpty { timedPoints.sortedBy { it.time } }
        points = points.filterIndexed { i, p -> i == 0 || p.latitude != points[i - 1].latitude || p.longitude != points[i - 1].longitude }
        if (points.size < 2) throw KmlException("The file has no route in it (no LineString or gx:Track with two or more points)")
        if (tunnelZones.isNotEmpty()) {
            points = points.map { p -> if (tunnelZones.any { inside(p, it) }) p.copy(tunnel = true) else p }
        }
        // A whole route marked as a tunnel is almost certainly a name like "Home to Work via the
        // M8 tunnel", so ignore it rather than replay a trip with no GPS at all.
        if (points.all { it.tunnel }) points = points.map { it.copy(tunnel = false) }

        return KmlRoute(documentName(doc.documentElement) ?: fallbackName, points)
    }

    private fun walk(
        el: Element,
        inTunnel: Boolean,
        pieces: MutableList<List<ReplayPoint>>,
        timedPoints: MutableList<ReplayPoint>,
        tunnelZones: MutableList<List<Pair<Double, Double>>>,
    ) {
        val name = el.localName ?: el.nodeName
        val tunnel = inTunnel || ((name == "Folder" || name == "Placemark") && isTunnel(el))
        if (name == "Placemark") {
            val time = placemarkTime(el)
            geometries(el).forEach { g ->
                when (g.localName) {
                    "LineString" -> coordinates(g).takeIf { it.isNotEmpty() }
                        ?.let { pieces += it.map { (lat, lon) -> ReplayPoint(lat, lon, tunnel) } }
                    "Track" -> track(g, tunnel).takeIf { it.isNotEmpty() }?.let { pieces += it }
                    "Polygon" -> if (tunnel) {
                        children(g).filter { it.localName == "outerBoundaryIs" }
                            .flatMap { b -> descendants(b, "coordinates") }
                            .forEach { c -> tunnelZones += parseCoordinates(c.textContent) }
                    }
                    "Point" -> if (time != null) {
                        coordinates(g).firstOrNull()?.let { (lat, lon) -> timedPoints += ReplayPoint(lat, lon, tunnel, time) }
                    }
                }
            }
            return
        }
        children(el).forEach { walk(it, tunnel, pieces, timedPoints, tunnelZones) }
    }

    /** The placemark's geometries, looking inside MultiGeometry and gx:MultiTrack. */
    private fun geometries(placemark: Element): List<Element> {
        val out = mutableListOf<Element>()
        fun add(e: Element) {
            when (e.localName) {
                "MultiGeometry", "MultiTrack" -> children(e).forEach(::add)
                "LineString", "Track", "Polygon", "Point" -> out += e
            }
        }
        children(placemark).forEach(::add)
        return out
    }

    private fun isTunnel(el: Element): Boolean {
        val ownName = children(el).firstOrNull { it.localName == "name" }?.textContent.orEmpty()
        if (Regex("\\btunnels?\\b", RegexOption.IGNORE_CASE).containsMatchIn(ownName)) return true
        val extended = children(el).firstOrNull { it.localName == "ExtendedData" } ?: return false
        val data = descendants(extended, "Data").map { it.getAttribute("name") to (children(it).firstOrNull { c -> c.localName == "value" }?.textContent ?: "") } +
            descendants(extended, "SimpleData").map { it.getAttribute("name") to it.textContent }
        return data.any { (k, v) -> k.equals("tunnel", ignoreCase = true) && v.trim().lowercase() in setOf("true", "yes", "1", "y") }
    }

    private fun placemarkTime(placemark: Element): Instant? =
        children(placemark).firstOrNull { it.localName == "TimeStamp" }
            ?.let { ts -> children(ts).firstOrNull { it.localName == "when" }?.textContent }
            ?.let(::parseTime)

    private fun track(track: Element, tunnel: Boolean): List<ReplayPoint> {
        val whens = children(track).filter { it.localName == "when" }.map { parseTime(it.textContent) }
        val coords = children(track).filter { it.localName == "coord" }.mapNotNull { c ->
            val parts = c.textContent.trim().split(Regex("\\s+"))
            val lon = parts.getOrNull(0)?.toDoubleOrNull()
            val lat = parts.getOrNull(1)?.toDoubleOrNull()
            if (lat == null || lon == null) null else lat to lon
        }
        val timesUsable = whens.size == coords.size
        return coords.mapIndexed { i, (lat, lon) -> ReplayPoint(lat, lon, tunnel, if (timesUsable) whens[i] else null) }
    }

    private fun coordinates(geometry: Element): List<Pair<Double, Double>> =
        children(geometry).firstOrNull { it.localName == "coordinates" }?.let { parseCoordinates(it.textContent) } ?: emptyList()

    /** KML coordinates: "lon,lat[,alt]" tuples separated by white space. Returns (lat, lon) pairs. */
    internal fun parseCoordinates(text: String): List<Pair<Double, Double>> =
        text.trim().split(Regex("\\s+")).mapNotNull { tuple ->
            val parts = tuple.split(',')
            val lon = parts.getOrNull(0)?.trim()?.toDoubleOrNull()
            val lat = parts.getOrNull(1)?.trim()?.toDoubleOrNull()
            if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) null else lat to lon
        }

    private fun parseTime(text: String): Instant? {
        val t = text.trim()
        return try {
            Instant.parse(t)
        } catch (e: DateTimeParseException) {
            try {
                OffsetDateTime.parse(t).toInstant()
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }

    /** Ray casting point-in-polygon test, fine for the few hundred metres a tunnel zone covers. */
    private fun inside(p: ReplayPoint, ring: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = ring.size - 1
        for (i in ring.indices) {
            val (latI, lonI) = ring[i]
            val (latJ, lonJ) = ring[j]
            if ((latI > p.latitude) != (latJ > p.latitude) &&
                p.longitude < (lonJ - lonI) * (p.latitude - latI) / (latJ - latI) + lonI
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun documentName(root: Element): String? {
        val doc = if (root.localName == "Document") root else children(root).firstOrNull { it.localName == "Document" } ?: root
        return children(doc).firstOrNull { it.localName == "name" }?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun children(el: Element): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = el.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) out += n as Element
        }
        return out
    }

    private fun descendants(el: Element, localName: String): List<Element> {
        val out = mutableListOf<Element>()
        fun visit(e: Element) {
            children(e).forEach { c ->
                if (c.localName == localName) out += c
                visit(c)
            }
        }
        visit(el)
        return out
    }
}
