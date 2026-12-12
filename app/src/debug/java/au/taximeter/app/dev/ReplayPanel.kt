package au.taximeter.app.dev

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.taximeter.app.meter.formatElapsed
import au.taximeter.app.meter.formatKm
import au.taximeter.fare.replay.KmlException
import au.taximeter.fare.replay.KmlParser
import au.taximeter.fare.replay.RouteReplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug builds only: test route controls on the meter screen. Load a KML/KMZ file (for example
 * from Downloads) to drive it instead of real GPS, speed it up, and drop GPS by hand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplayPanel(sim: SimulatedGps, tripActive: Boolean, modifier: Modifier = Modifier) {
    val state by sim.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            error = null
            val result = withContext(Dispatchers.IO) { runCatching { readRoute(context, uri) } }
            result.onSuccess(sim::load).onFailure { e ->
                error = if (e is KmlException) e.message else "Couldn't read that file: ${e.message}"
            }
        }
    }

    OutlinedCard(modifier = modifier.fillMaxWidth().testTag("test-route")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Test route (debug build)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                val route = state.route
                if (route == null) {
                    TextButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = !tripActive,
                        modifier = Modifier.testTag("load-route"),
                    ) { Text("Load KML/KMZ") }
                } else {
                    TextButton(onClick = sim::clear, enabled = !tripActive) { Text("Use real GPS") }
                }
            }

            val route = state.route
            if (route == null) {
                Text("Using real GPS", style = MaterialTheme.typography.bodySmall)
            } else {
                val timing = if (route.hasTimes) "times from file" else "${RouteReplay.DEFAULT_SPEED_KMH.toInt()} km/h"
                val tunnels = when (route.tunnelCount) {
                    0 -> "no tunnels"
                    1 -> "1 tunnel"
                    else -> "${route.tunnelCount} tunnels"
                }
                Text(route.name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${formatKm(state.lengthMetres / 1000)} · ${formatElapsed(state.durationMillis)} · $timing · $tunnels",
                    style = MaterialTheme.typography.bodySmall,
                )
                val where = when {
                    !tripActive -> "Starts when you press Start"
                    state.progressMillis >= state.durationMillis -> "Arrived, parked at the end"
                    state.inTunnel -> "In a tunnel: no GPS"
                    else -> "Driving"
                }
                Text(
                    "${formatElapsed(state.progressMillis.coerceIn(0L, state.durationMillis).takeIf { tripActive } ?: 0L)} of " +
                        "${formatElapsed(state.durationMillis)} · $where",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("route-progress"),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    SPEEDS.forEachIndexed { i, factor ->
                        SegmentedButton(
                            selected = state.speedUp == factor,
                            onClick = { sim.setSpeedUp(factor) },
                            shape = SegmentedButtonDefaults.itemShape(i, SPEEDS.size),
                        ) { Text("${factor}x") }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Drop GPS (simulate a tunnel)", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = state.dropGps,
                    onCheckedChange = sim::setDropGps,
                    modifier = Modifier.testTag("drop-gps"),
                )
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private val SPEEDS = listOf(1, 5, 20, 60)

private fun readRoute(context: Context, uri: Uri) =
    KmlParser.parse(
        bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw KmlException("Couldn't open the file"),
        fallbackName = displayName(context, uri) ?: "Test route",
    )

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
    }
