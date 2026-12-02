package au.taximeter.app.meter

import java.util.Locale

/** Formats metered time as `H:MM:SS`, for example `0:07:05`. */
fun formatElapsed(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
}

/** Formats a distance in kilometres with two decimals, for example `3.47 km`. */
fun formatKm(km: Double): String = String.format(Locale.ROOT, "%.2f km", km)
