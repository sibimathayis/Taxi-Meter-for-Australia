package au.taximeter.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import au.taximeter.fare.trip.LocationFix

/**
 * Streams fixes from the phone's GPS chip, about once a second.
 *
 * Uses the platform [LocationManager] rather than Google Play Services, so it works on phones
 * without Google apps and adds no dependency. Callbacks arrive on the main thread.
 */
class GpsLocationSource(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listener: LocationListener? = null

    /** True if the user has granted precise (fine) location. */
    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** True if location (GPS) is switched on in the phone's settings. */
    fun isGpsEnabled(): Boolean =
        LocationManagerCompat.isLocationEnabled(locationManager) &&
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    /**
     * Starts updates. [onFix] gets each new fix and [onGpsEnabledChanged] is told when the user
     * turns location off or on. Does nothing if permission is missing; check [hasPermission] first.
     */
    fun start(onFix: (LocationFix) -> Unit, onGpsEnabledChanged: (Boolean) -> Unit) {
        stop()
        if (!hasPermission()) return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) = onFix(location.toFix())

            // Overridden explicitly: on Android 10 and lower these are not default methods.
            override fun onProviderEnabled(provider: String) = onGpsEnabledChanged(true)
            override fun onProviderDisabled(provider: String) = onGpsEnabledChanged(false)

            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        listener = l
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MILLIS,
                0f, // send updates while standing still too, so waiting time keeps ticking
                l,
                Looper.getMainLooper(),
            )
        } catch (e: SecurityException) {
            // Permission was revoked between the check and the request.
            listener = null
        }
    }

    fun stop() {
        listener?.let { locationManager.removeUpdates(it) }
        listener = null
    }

    private fun Location.toFix() = LocationFix(
        latitude = latitude,
        longitude = longitude,
        // A fix with no accuracy estimate can't be trusted, so it is filtered out by the meter.
        accuracyMetres = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
        elapsedMillis = elapsedRealtimeNanos / 1_000_000,
    )

    private companion object {
        const val UPDATE_INTERVAL_MILLIS = 1_000L
    }
}
