package au.taximeter.app.route

import android.content.ActivityNotFoundException
import android.graphics.DashPathEffect
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.app.receipt.receiptsUri
import au.taximeter.app.R
import au.taximeter.fare.route.Leg
import au.taximeter.fare.route.TrackPoint
import au.taximeter.fare.route.TripRoute
import au.taximeter.fare.route.WaitingPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The route of trip [tripId] on an OpenStreetMap map (KAN-35), with Open in Google Maps and Share GPX. */
@Composable
fun RouteMapRoute(tripId: Long, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { TripHistoryStore.get(context) }
    var route by remember { mutableStateOf<TripRoute?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(tripId) {
        route = withContext(Dispatchers.IO) { store.loadRoute(tripId) }
        loaded = true
    }
    BackHandler(onBack = onClose)

    Column(modifier = modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text("Route", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose, modifier = Modifier.testTag("close")) { Text("Done") }
        }
        val r = route
        when {
            !loaded -> Text("Loading…", modifier = Modifier.padding(16.dp))
            r == null || r.points.size < 2 -> Text(
                "No route was saved for this trip. Routes are kept for trips taken since this feature was added, " +
                    "once GPS has a fix.",
                modifier = Modifier.padding(16.dp).testTag("no-route"),
            )
            else -> {
                Text(
                    "${formatTime(r, r.start!!)} pick-up to ${formatTime(r, r.end!!)} drop-off",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    OutlinedButton(onClick = { openInGoogleMaps(context, r) }, modifier = Modifier.weight(1f).testTag("google-maps")) {
                        Text("Open in Google Maps")
                    }
                    OutlinedButton(onClick = { shareGpx(context, r) }, modifier = Modifier.weight(1f).testTag("share-gpx")) {
                        Text("Share GPX")
                    }
                }
                ChargingLegend(r)
                RouteMap(r, modifier = Modifier.weight(1f).fillMaxWidth())
                Text(
                    "Map © OpenStreetMap contributors. Google Maps shows an approximate route through points on this one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** What the line colours mean, and how much of the trip was charged as waiting (KAN-36). */
@Composable
private fun ChargingLegend(route: TripRoute) {
    val stops = route.waitingPeriods().size
    Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).testTag("legend")) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendItem(Color(DISTANCE_COLOUR), "Distance rate")
            LegendItem(Color(WAITING_COLOUR), "Waiting time")
            LegendItem(Color(GAP_COLOUR), "No GPS")
        }
        Text(
            "Waiting time charged: ${formatDuration(route.waitingMillis)}" +
                if (stops > 0) " · $stops ${if (stops == 1) "stop" else "stops"} pinned, tap a pin for details" else "",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun LegendItem(colour: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(width = 16.dp, height = 4.dp).background(colour))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * An OpenStreetMap map showing [route] with pick-up and drop-off pins, zoomed to fit. The line is
 * purple where the distance rate was charged and orange where waiting time was, with a pin at each
 * stop charged as waiting; tap a pin for how long it was and what it cost (KAN-36).
 */
@Composable
fun RouteMap(route: TripRoute, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val map = remember {
        configureOsmdroid(context)
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            isTilesScaledToDpi = true
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, map) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            map.onDetach()
        }
    }
    AndroidView(
        factory = { map },
        modifier = modifier.testTag("route-map"),
        update = { view -> drawRoute(view, route) },
    )
}

private fun drawRoute(map: MapView, route: TripRoute) {
    val points = route.points.map { GeoPoint(it.lat, it.lon) }
    map.overlays.clear()
    // One line per stretch charged the same way (KAN-36).
    route.stretches().forEach { stretch ->
        map.overlays.add(segment(map, stretch.points.map { GeoPoint(it.lat, it.lon) }, stretch.leg))
    }
    route.waitingPeriods().forEach { map.overlays.add(waitingPin(map, route, it)) }
    map.overlays.add(pin(map, points.first(), "Pick-up", formatTime(route, route.start!!)))
    map.overlays.add(pin(map, points.last(), "Drop-off", formatTime(route, route.end!!)))
    val box = BoundingBox.fromGeoPointsSafe(points)
    if (map.width > 0 && map.height > 0) {
        map.zoomToBoundingBox(box, false, 96)
    } else {
        map.addOnFirstLayoutListener { _, _, _, _, _ -> map.zoomToBoundingBox(box, false, 96) }
    }
    map.invalidate()
}

private fun segment(map: MapView, points: List<GeoPoint>, leg: Leg) = Polyline(map).apply {
    setPoints(points)
    outlinePaint.color = when (leg) {
        Leg.DISTANCE -> DISTANCE_COLOUR
        Leg.WAITING -> WAITING_COLOUR
        Leg.GAP -> GAP_COLOUR
        Leg.START -> PAUSED_COLOUR
    }
    outlinePaint.strokeWidth = 12f
    outlinePaint.isAntiAlias = true
    if (leg == Leg.GAP || leg == Leg.START) outlinePaint.pathEffect = DashPathEffect(floatArrayOf(24f, 16f), 0f)
}

/** A pin where waiting time was charged; tapping it shows how long and roughly what it cost. */
private fun waitingPin(map: MapView, route: TripRoute, period: WaitingPeriod) = Marker(map).apply {
    position = GeoPoint(period.at.lat, period.at.lon)
    icon = ContextCompat.getDrawable(map.context, R.drawable.waiting_pin)
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    title = "Waiting ${formatDuration(period.millis)}"
    snippet = buildString {
        append(formatClock(route, period.startMillis)).append(" to ").append(formatClock(route, period.endMillis))
        period.charge?.let { append("<br>About $it at the waiting rate") }
    }
}

private fun pin(map: MapView, at: GeoPoint, title: String, snippet: String) = Marker(map).apply {
    position = at
    this.title = title
    this.snippet = snippet
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
}

/** osmdroid settings: identify the app to the OpenStreetMap tile servers and cache tiles in the app's own cache. */
private fun configureOsmdroid(context: Context) {
    Configuration.getInstance().apply {
        userAgentValue = context.packageName
        osmdroidBasePath = File(context.cacheDir, "osmdroid")
        osmdroidTileCache = File(osmdroidBasePath, "tiles")
    }
}

private fun openInGoogleMaps(context: Context, route: TripRoute) {
    val url = route.googleMapsUrl() ?: return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        // No maps app or browser; nothing else to do.
    }
}

/** Writes the route as a GPX file and opens the share sheet, so it can be opened in any map app. */
private fun shareGpx(context: Context, route: TripRoute) {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val name = "taxi-trip-${fileTime(route)}"
    val file = File(dir, "$name.gpx")
    runCatching { file.writeText(route.toGpx("Taxi trip ${formatTime(route, route.start!!)}")) }.onFailure { return }
    val uri = receiptsUri(context, file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/gpx+xml"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Taxi trip route")
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, "Share route"))
    } catch (e: ActivityNotFoundException) {
        // Nothing can take the file.
    }
}

private const val DISTANCE_COLOUR = 0xFF6A1B9A.toInt() // purple
private const val WAITING_COLOUR = 0xFFEF6C00.toInt() // orange
private const val GAP_COLOUR = 0xFF757575.toInt() // grey, dashed: GPS lost
private const val PAUSED_COLOUR = 0xFFBDBDBD.toInt() // light grey, dashed: meter paused, not charged
private val clockFormat = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.ENGLISH)

/** For example `1 min 20 s`. */
fun formatDuration(millis: Long): String {
    val total = (millis + 500) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return when {
        h > 0 -> "$h h $m min"
        m > 0 -> if (s > 0) "$m min $s s" else "$m min"
        else -> "$s s"
    }
}

private fun formatClock(route: TripRoute, millis: Long): String =
    route.timeAt(millis).atZone(ZoneId.systemDefault()).format(clockFormat).replace("AM", "am").replace("PM", "pm")
private val timeFormat = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
private val fileFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT)

/** For example `Sat 12 Dec, 9:30 pm`, in the phone's time zone. */
fun formatTime(route: TripRoute, p: TrackPoint): String =
    route.timeOf(p).atZone(ZoneId.systemDefault()).format(timeFormat).replace("AM", "am").replace("PM", "pm")

private fun fileTime(route: TripRoute) = route.timeOf(route.start!!).atZone(ZoneId.systemDefault()).format(fileFormat)
