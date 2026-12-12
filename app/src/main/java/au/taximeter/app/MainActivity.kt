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
import au.taximeter.app.receipt.ReceiptDetailsDialog
import au.taximeter.app.receipt.ReceiptDetailsStore
import au.taximeter.app.receipt.shareReceipt
import au.taximeter.app.meter.MeterRoute
import au.taximeter.app.rates.FareSettingsRoute
import au.taximeter.app.ui.theme.TaxiMeterTheme

private const val SCREEN_METER = "meter"
private const val SCREEN_FARE_SETTINGS = "fare-settings"
private const val SCREEN_HISTORY = "history"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TaxiMeterTheme {
                // Which screen is showing: the meter, Fare settings or Trip history.
                var screen by rememberSaveable { mutableStateOf(SCREEN_METER) }
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val inner = Modifier.padding(innerPadding)
                    when (screen) {
                        SCREEN_FARE_SETTINGS -> FareSettingsRoute(onClose = { screen = SCREEN_METER }, modifier = inner)
                        SCREEN_HISTORY -> HistoryWithReceipts(onClose = { screen = SCREEN_METER }, modifier = inner)
                        else -> MeterRoute(
                            onOpenFareSettings = { screen = SCREEN_FARE_SETTINGS },
                            onOpenHistory = { screen = SCREEN_HISTORY },
                            modifier = inner,
                        )
                    }
                }
            }
        }
    }
}

/** Trip history with a Share receipt button on each trip and the receipt details editor (KAN-29). */
@Composable
private fun HistoryWithReceipts(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { ReceiptDetailsStore(context) }
    var editDetails by rememberSaveable { mutableStateOf(false) }
    TripHistoryRoute(
        onClose = onClose,
        modifier = modifier,
        tripActions = { trip ->
            TextButton(onClick = { shareReceipt(context, trip) }, modifier = Modifier.testTag("share-receipt")) {
                Text("Share receipt")
            }
        },
        headerActions = {
            TextButton(onClick = { editDetails = true }, modifier = Modifier.testTag("receipt-details")) { Text("Receipt details") }
        },
    )
    if (editDetails) {
        ReceiptDetailsDialog(
            initial = store.details,
            onSave = { store.details = it; editDetails = false },
            onDismiss = { editDetails = false },
        )
    }
}
