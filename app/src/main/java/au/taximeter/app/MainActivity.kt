package au.taximeter.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import au.taximeter.app.history.TripHistoryRoute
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
                        SCREEN_HISTORY -> TripHistoryRoute(onClose = { screen = SCREEN_METER }, modifier = inner)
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
