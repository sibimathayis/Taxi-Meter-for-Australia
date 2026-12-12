package au.taximeter.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import au.taximeter.app.history.TripHistoryRoute
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.app.receipt.PassengerNotesSection
import au.taximeter.app.report.FareReportDialog
import au.taximeter.app.route.RouteMapRoute
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.app.receipt.shareReceipt
import au.taximeter.app.meter.MeterRoute
import au.taximeter.app.rates.FareSettingsRoute
import au.taximeter.app.ui.theme.TaxiMeterTheme

private const val SCREEN_METER = "meter"
private const val SCREEN_FARE_SETTINGS = "fare-settings"
private const val SCREEN_HISTORY = "history"
private const val SCREEN_ROUTE = "route"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TaxiMeterTheme {
                // Which screen is showing: the meter, Fare settings or Trip history.
                var screen by rememberSaveable { mutableStateOf(SCREEN_METER) }
                // The trip whose route map is open, and the screen to go back to from it (KAN-35).
                var routeTripId by rememberSaveable { mutableStateOf<Long?>(null) }
                var routeBack by rememberSaveable { mutableStateOf(SCREEN_METER) }
                fun openRoute(id: Long) {
                    routeBack = screen
                    routeTripId = id
                    screen = SCREEN_ROUTE
                }
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val inner = Modifier.padding(innerPadding)
                    when (screen) {
                        SCREEN_FARE_SETTINGS -> FareSettingsRoute(onClose = { screen = SCREEN_METER }, modifier = inner)
                        SCREEN_HISTORY -> HistoryWithReceipts(
                            onClose = { screen = SCREEN_METER },
                            onOpenRoute = ::openRoute,
                            modifier = inner,
                        )
                        SCREEN_ROUTE -> RouteMapRoute(
                            tripId = routeTripId ?: 0L,
                            onClose = { screen = routeBack },
                            modifier = inner,
                        )
                        else -> MeterRoute(
                            onOpenFareSettings = { screen = SCREEN_FARE_SETTINGS },
                            onOpenHistory = { screen = SCREEN_HISTORY },
                            onOpenRoute = ::openRoute,
                            modifier = inner,
                        )
                    }
                }
            }
        }
    }
}

/** Trip history with each trip's driver's receipt (KAN-34) and a Share trip button (KAN-29). */
@Composable
private fun HistoryWithReceipts(onClose: () -> Unit, onOpenRoute: (Long) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { TripHistoryStore.get(context) }
    // The trip whose fare report dialog is open (KAN-37).
    var reportTrip by remember { mutableStateOf<TripRecord?>(null) }
    TripHistoryRoute(
        onClose = onClose,
        modifier = modifier,
        tripActions = { trip ->
            TextButton(onClick = { onOpenRoute(trip.id) }, modifier = Modifier.testTag("route-map")) { Text("Route map") }
            TextButton(onClick = { reportTrip = trip }, modifier = Modifier.testTag("fare-report")) { Text("Report") }
            TextButton(
                onClick = { shareReceipt(context, trip, store.history.value?.notesFor(trip.id) ?: PassengerNotes()) },
                modifier = Modifier.testTag("share-receipt"),
            ) { Text("Share trip") }
        },
        tripDetails = { trip -> PassengerNotesSection(tripId = trip.id, calculated = trip.total) },
    )
    reportTrip?.let { FareReportDialog(trip = it, onDismiss = { reportTrip = null }) }
}
