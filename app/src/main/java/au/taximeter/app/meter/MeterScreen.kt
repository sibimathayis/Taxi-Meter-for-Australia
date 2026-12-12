package au.taximeter.app.meter

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import au.taximeter.app.BuildConfig
import au.taximeter.app.dev.DevTools
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.app.receipt.PassengerNotesSection
import au.taximeter.app.receipt.shareReceipt
import au.taximeter.app.report.FareReportDialog
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.TripRecord
import au.taximeter.app.ui.theme.TaxiMeterTheme
import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.trip.MeterReading
import au.taximeter.fare.trip.TripState

/** The meter screen, wired to its [MeterViewModel], GPS and the location permission prompt. */
@Composable
fun MeterRoute(
    onOpenFareSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenHistory: () -> Unit = {},
    /** Opens the route map of a finished trip, by trip id (KAN-35). */
    onOpenRoute: (tripId: Long) -> Unit = {},
    meterViewModel: MeterViewModel = viewModel(),
) {
    val viewModel = meterViewModel.meter
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var askedForNotifications by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        // Approximate location alone is not accurate enough to measure a fare.
        // Notifications are optional: without them the meter still runs in the background, the
        // running-fare notification just isn't shown.
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            permissionDenied = false
            viewModel.start()
        } else {
            permissionDenied = true
        }
    }

    // The driver may have turned location on in Settings and come back.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshGpsEnabled()
        if (hasFineLocation(context)) permissionDenied = false
        onPauseOrDispose { }
    }

    KeepScreenOn(ui.reading.state == TripState.RUNNING || ui.reading.state == TripState.PAUSED)

    val summary = ui.summary
    var showReport by rememberSaveable { mutableStateOf(false) }
    if (summary != null) {
        TripSummaryScreen(
            summary = summary,
            tollNote = ui.tollStatus.message(),
            onAddExtra = viewModel::addExtra,
            onRemoveExtra = viewModel::removeExtra,
            onNewTrip = viewModel::newTrip,
            modifier = modifier,
            onShareReceipt = {
                val record = TripRecord.from(summary, ui.regionLabel)
                val notes = TripHistoryStore.get(context).history.value?.notesFor(record.id) ?: PassengerNotes()
                shareReceipt(context, record, notes)
            },
            onViewRoute = { onOpenRoute(summary.trip.startedAt.toEpochMilli()) },
            onFareReport = { showReport = true },
            passengerSection = {
                PassengerNotesSection(tripId = summary.trip.startedAt.toEpochMilli(), calculated = summary.total)
            },
            fixedFare = ui.fixedFare,
            onUseFixedFare = viewModel::useFixedFare,
            onUseMeteredFare = viewModel::useMeteredFare,
        )
        if (showReport) {
            FareReportDialog(trip = TripRecord.from(summary, ui.regionLabel), onDismiss = { showReport = false })
        }
        TollDialogs(
            status = ui.tollStatus,
            onAddTolls = viewModel::addReviewedTolls,
            onSkipTolls = viewModel::skipTolls,
        )
    } else {
        MeterScreen(
            state = ui,
            permissionDenied = permissionDenied,
            modifier = modifier,
            onStart = {
                val missing = missingStartPermissions(context)
                if (missing.isEmpty() || (hasFineLocation(context) && askedForNotifications)) {
                    viewModel.start()
                } else {
                    // Asked once per screen: a driver who declines notifications is not asked at every Start.
                    askedForNotifications = true
                    permissionLauncher.launch(missing.toTypedArray())
                }
            },
            onPause = viewModel::pause,
            onResume = viewModel::resume,
            onStop = viewModel::stop,
            onNewTrip = viewModel::newTrip,
            onOpenFareSettings = onOpenFareSettings,
            onOpenHistory = onOpenHistory,
            onOpenAppSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            },
            onOpenLocationSettings = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            versionText = formatVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.GIT_COMMIT),
            // Debug builds only: KML test route replay and Drop GPS. Nothing in release builds.
            devPanel = {
                DevTools.Panel(
                    source = viewModel.location,
                    tripActive = ui.reading.state == TripState.RUNNING || ui.reading.state == TripState.PAUSED,
                    modifier = Modifier.padding(top = 8.dp),
                )
            },
        )
    }
}

/** The meter screen itself, with no Android dependencies, so it can be previewed and tested. */
@Composable
fun MeterScreen(
    state: MeterUiState,
    permissionDenied: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onNewTrip: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFareSettings: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    versionText: String = "",
    devPanel: @Composable () -> Unit = {},
) {
    val reading = state.reading
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = "Taxi Meter", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            // Fares can only be changed between trips, never while the meter is running.
            if (reading.state == TripState.READY) {
                TextButton(onClick = onOpenHistory, modifier = Modifier.testTag("trip-history")) { Text("Trip history") }
                TextButton(onClick = onOpenFareSettings, modifier = Modifier.testTag("fare-settings")) { Text("Fare settings") }
            }
        }
        Text(
            text = statusText(reading),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.testTag("status"),
        )
        devPanel()

        Spacer(Modifier.weight(1f))

        Text(
            text = (reading.total ?: Money.ZERO).toString(),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("fare"),
        )
        reading.fare?.let { Text(rateText(it, reading.levies), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("rate")) }
        // Picked up at the airport: the fixed fare must be shown while the trip runs (KAN-32).
        state.fixedFare?.takeIf { reading.state == TripState.RUNNING || reading.state == TripState.PAUSED }?.let {
            Text(
                text = "${it.name}: ${it.standard} (maxi-taxi ${it.maxi}) if the trip ends in the CBD",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp).testTag("fixed-fare-offer"),
            )
        }

        Spacer(Modifier.height(24.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Figure(label = "Distance", value = formatKm(reading.distanceKm), tag = "distance")
            Figure(label = "Time", value = formatElapsed(reading.elapsedMillis), tag = "time")
        }

        Spacer(Modifier.height(16.dp))
        when {
            permissionDenied -> Notice(
                text = "Taxi Meter needs precise location to measure the distance driven.",
                action = "Open settings",
                onAction = onOpenAppSettings,
            )
            reading.state == TripState.RUNNING && !state.gpsEnabled -> Notice(
                text = "Location is off, so distance is not being measured.",
                action = "Turn on location",
                onAction = onOpenLocationSettings,
            )
            reading.state == TripState.RUNNING && reading.gpsLost -> Text(
                text = "GPS signal lost (tunnel?). The distance will be added when it comes back.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.testTag("gps"),
            )
            reading.state == TripState.RUNNING -> Text(
                text = reading.gpsAccuracyMetres?.let { "GPS ±${it.toInt()} m" } ?: "Waiting for GPS signal…",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("gps"),
            )
        }

        Spacer(Modifier.weight(1f))
        Controls(reading.state, onStart, onPause, onResume, onStop, onNewTrip)

        if (state.regionLabel.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Fare area: ${state.regionLabel}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("fare-area"),
            )
        }
        if (versionText.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = versionText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("version"),
            )
        }
    }
}

@Composable
private fun Controls(
    state: TripState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onNewTrip: () -> Unit,
) {
    val big = Modifier.fillMaxWidth().height(64.dp)
    when (state) {
        TripState.READY -> Button(onClick = onStart, modifier = big) { Text("Start", style = MaterialTheme.typography.titleLarge) }
        TripState.RUNNING, TripState.PAUSED -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state == TripState.RUNNING) {
                OutlinedButton(onClick = onPause, modifier = big.weight(1f)) { Text("Pause", style = MaterialTheme.typography.titleLarge) }
            } else {
                OutlinedButton(onClick = onResume, modifier = big.weight(1f)) { Text("Resume", style = MaterialTheme.typography.titleLarge) }
            }
            Button(
                onClick = onStop,
                modifier = big.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("Stop", style = MaterialTheme.typography.titleLarge) }
        }
        // Normally the trip summary is showing instead of the meter once the trip has stopped.
        TripState.STOPPED -> Button(onClick = onNewTrip, modifier = big) { Text("New trip", style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
private fun Figure(label: String, value: String, tag: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onAction) { Text(action) }
    }
}

/** Keeps the display on while [keepOn], so the meter stays visible and GPS keeps updating. */
@Composable
private fun KeepScreenOn(keepOn: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }
}

private fun statusText(reading: MeterReading) = when (reading.state) {
    TripState.READY -> "Ready"
    TripState.RUNNING -> "Hired"
    TripState.PAUSED -> "Paused"
    TripState.STOPPED -> "Trip ended"
}

private fun rateText(fare: Fare, levies: List<Charge>): String {
    val rate = "${fare.distanceRateId.replaceFirstChar { it.uppercase() }} rate"
    // The fare shown includes the levies, so say so.
    val levyNotes = levies.map { "incl. ${it.name} ${it.amount}" }
    return (listOf(rate) + fare.extraCharges.map { it.name } + levyNotes).joinToString(" · ")
}

/** Permissions to ask for at Start: precise location, and on Android 13+ notifications for the running fare. */
private fun missingStartPermissions(context: Context): List<String> = buildList {
    if (!hasFineLocation(context)) {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private fun hasFineLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

@Preview(showBackground = true, heightDp = 640)
@Composable
private fun RunningMeterPreview() {
    TaxiMeterTheme {
        MeterScreen(
            state = MeterUiState(
                MeterReading(
                    state = TripState.RUNNING,
                    fare = Fare(
                        hiringCharge = Money(517),
                        extraCharges = listOf(Charge("Peak time hiring charge", Money(265))),
                        distanceCharge = Money(1_044),
                        waitingCharge = Money(226),
                        distanceRateId = "night",
                    ),
                    distanceKm = 4.0,
                    elapsedMillis = 725_000,
                    gpsAccuracyMetres = 4.0,
                    levies = listOf(Charge("NSW Government levy", Money(132))),
                ),
            ),
            permissionDenied = false,
            onStart = {}, onPause = {}, onResume = {}, onStop = {}, onNewTrip = {},
            onOpenAppSettings = {}, onOpenLocationSettings = {},
            versionText = "v0.1.0 (1) · a1b2c3d",
        )
    }
}
