package au.taximeter.app.meter

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import au.taximeter.app.MainActivity
import au.taximeter.app.R
import au.taximeter.fare.trip.TripState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the meter running while the screen is off or the app is minimised (KAN-25).
 *
 * A foreground service of type location: while it runs, Android treats the app as in use, so GPS keeps
 * delivering fixes to [MeterController] and the process is not frozen. It shows an ongoing notification
 * with the running fare; tapping it opens the meter. A partial wake lock keeps the CPU awake so the
 * fare and waiting time keep ticking with the screen off. Runs from Start until Stop or New trip.
 */
class MeterService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var updates: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val meter = MeterController.get(application)
        // Must call startForeground promptly after startForegroundService, whatever happens next.
        val first = notification(meterNotificationText(meter.ui.value))
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type)
        } catch (e: RuntimeException) {
            // Android 14+ refuses a location service without location permission, or when started from
            // the background. The meter still works while the app is on screen.
            stopSelf()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        updates?.cancel()
        updates = scope.launch {
            meter.ui.map(::meterNotificationText).distinctUntilChanged().collect { text ->
                if (canNotify()) NotificationManagerCompat.from(this@MeterService).notify(NOTIFICATION_ID, notification(text))
            }
        }
        // If Android kills the process, the trip is gone too, so there is nothing to restart.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TaxiMeter:trip").apply {
            setReferenceCounted(false)
            acquire(MAX_WAKE_LOCK_MILLIS)
        }
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_meter)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()

    companion object {
        private const val CHANNEL_ID = "meter"
        private const val NOTIFICATION_ID = 1
        /** Safety net so a lost Stop can never hold the CPU awake for ever. */
        private const val MAX_WAKE_LOCK_MILLIS = 12L * 60 * 60 * 1000

        fun start(app: Application) {
            try {
                ContextCompat.startForegroundService(app, Intent(app, MeterService::class.java))
            } catch (e: RuntimeException) {
                // Not allowed to start from the background (Android 12+); the meter still runs on screen.
            }
        }

        fun stop(app: Application) {
            app.stopService(Intent(app, MeterService::class.java))
        }

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val channel = NotificationChannel(CHANNEL_ID, "Running meter", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows the fare while a trip is running"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}

/** The notification line for the meter, for example `Meter running · $12.34 · 3.47 km`. */
fun meterNotificationText(state: MeterUiState): String {
    val r = state.reading
    val status = when (r.state) {
        TripState.RUNNING -> if (r.gpsLost) "Meter running (no GPS)" else "Meter running"
        TripState.PAUSED -> "Meter paused"
        else -> "Trip ended"
    }
    val fare = r.total ?: return status
    return "$status · $fare · ${formatKm(r.distanceKm)}"
}
