package au.taximeter.app.dev

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import au.taximeter.app.location.GpsLocationSource
import au.taximeter.app.location.LocationSource

/**
 * Release builds: real GPS only, and no test tools on screen. The debug build's version of this
 * file (app/src/debug) adds KML route replay and the Drop GPS switch.
 */
object DevTools {
    fun locationSource(context: Context): LocationSource = GpsLocationSource(context)

    @Suppress("UNUSED_PARAMETER")
    @Composable
    fun Panel(source: LocationSource, tripActive: Boolean, modifier: Modifier = Modifier) = Unit
}
