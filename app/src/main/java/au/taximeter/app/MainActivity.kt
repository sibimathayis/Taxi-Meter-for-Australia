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
import au.taximeter.app.meter.MeterRoute
import au.taximeter.app.rates.FareSettingsRoute
import au.taximeter.app.ui.theme.TaxiMeterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TaxiMeterTheme {
                var showFareSettings by rememberSaveable { mutableStateOf(false) }
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    if (showFareSettings) {
                        FareSettingsRoute(onClose = { showFareSettings = false }, modifier = Modifier.padding(innerPadding))
                    } else {
                        MeterRoute(onOpenFareSettings = { showFareSettings = true }, modifier = Modifier.padding(innerPadding))
                    }
                }
            }
        }
    }
}
