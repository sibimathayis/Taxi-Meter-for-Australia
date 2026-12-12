package au.taximeter.app.receipt

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.receipt.Receipt
import au.taximeter.fare.receipt.ReceiptDetails
import java.time.ZoneId

/** Keeps the business details printed on receipts, as the driver typed them (KAN-29). */
class ReceiptDetailsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("receipt_details", Context.MODE_PRIVATE)

    var details: ReceiptDetails
        get() = ReceiptDetails(
            businessName = prefs.getString("businessName", "") ?: "",
            abn = prefs.getString("abn", "") ?: "",
            vehicle = prefs.getString("vehicle", "") ?: "",
            driver = prefs.getString("driver", "") ?: "",
        )
        set(value) {
            prefs.edit()
                .putString("businessName", value.businessName.trim())
                .putString("abn", value.abn.trim())
                .putString("vehicle", value.vehicle.trim())
                .putString("driver", value.driver.trim())
                .apply()
        }
}

/**
 * Opens the Android share sheet with a receipt for [trip], so the driver can email it, text it or
 * send it with any other app. The receipt is plain text in the message body.
 */
fun shareReceipt(context: Context, trip: TripRecord) {
    val receipt = Receipt.of(trip, ReceiptDetailsStore(context).details, ZoneId.systemDefault())
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, receipt.subject)
        putExtra(Intent.EXTRA_TEXT, receipt.text)
    }
    val chooser = Intent.createChooser(send, "Share receipt")
    if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        // No app can share text; nothing else to do.
    }
}

/** Lets the driver set the business name, ABN, taxi and driver shown on receipts. */
@Composable
fun ReceiptDetailsDialog(initial: ReceiptDetails, onSave: (ReceiptDetails) -> Unit, onDismiss: () -> Unit) {
    var business by rememberSaveable { mutableStateOf(initial.businessName) }
    var abn by rememberSaveable { mutableStateOf(initial.abn) }
    var vehicle by rememberSaveable { mutableStateOf(initial.vehicle) }
    var driver by rememberSaveable { mutableStateOf(initial.driver) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Receipt details") },
        text = {
            Column {
                Text("Shown at the top of every receipt. With an ABN the receipt is a tax invoice showing the GST.")
                Field("Business name", business, "receipt-business") { business = it }
                Field("ABN", abn, "receipt-abn") { abn = it }
                Field("Taxi plate or licence", vehicle, "receipt-vehicle") { vehicle = it }
                Field("Driver", driver, "receipt-driver") { driver = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ReceiptDetails(business, abn, vehicle, driver)) }, modifier = Modifier.testTag("receipt-save")) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Field(label: String, value: String, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
