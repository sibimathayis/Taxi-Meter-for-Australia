package au.taximeter.app.dev

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import au.taximeter.app.location.GpsLocationSource
import au.taximeter.app.location.LocationSource

/**
 * Debug builds only: test tools for the meter. Real GPS is wrapped in a [SimulatedGps], which can
 * play a KML/KMZ route instead and drop the signal on demand. Release builds use the stub in
 * app/src/release, so none of this reaches drivers.
 */
object DevTools {
    fun locationSource(context: Context): LocationSource = SimulatedGps(GpsLocationSource(context))

    @Composable
    fun Panel(source: LocationSource, tripActive: Boolean, modifier: Modifier = Modifier) {
        if (source is SimulatedGps) ReplayPanel(source, tripActive, modifier)
    }
}
