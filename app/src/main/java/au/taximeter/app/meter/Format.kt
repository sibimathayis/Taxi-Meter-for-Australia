package au.taximeter.app.meter

import java.util.Locale

/** Formats metered time as `H:MM:SS`, for example `0:07:05`. */
fun formatElapsed(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
}

/** Formats a distance in kilometres with two decimals, for example `3.47 km`. */
fun formatKm(km: Double): String = String.format(Locale.ROOT, "%.2f km", km)

/**
 * Formats the app version for the meter screen, for example `v0.1.0 (1) · a1b2c3d`.
 * The commit is left out when the build could not read it.
 */
fun formatVersion(versionName: String, versionCode: Int, commit: String): String {
    val base = "v$versionName ($versionCode)"
    return if (commit.isBlank()) base else "$base · $commit"
}
