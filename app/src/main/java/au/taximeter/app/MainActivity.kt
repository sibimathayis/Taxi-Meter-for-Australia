package au.taximeter.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import au.taximeter.app.meter.MeterRoute
import au.taximeter.app.ui.theme.TaxiMeterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TaxiMeterTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MeterRoute(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}
