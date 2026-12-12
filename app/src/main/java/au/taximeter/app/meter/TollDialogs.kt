package au.taximeter.app.meter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import au.taximeter.app.ui.theme.TaxiMeterTheme
import au.taximeter.fare.Money
import au.taximeter.fare.toll.TollCharge

/**
 * The dialogs shown over the trip summary while tolls are worked out after Stop: a "Calculating tolls" dialog during
 * the lookup, then the tolls found and their total for the driver to add or leave off. Nothing shows otherwise.
 */
@Composable
fun TollDialogs(status: TollStatus, onAddTolls: () -> Unit, onSkipTolls: () -> Unit) {
    when (status) {
        TollStatus.Checking -> CalculatingTollsDialog(onSkip = onSkipTolls)
        is TollStatus.Review -> ReviewTollsDialog(status, onAdd = onAddTolls, onSkip = onSkipTolls)
        else -> Unit
    }
}

// Neither dialog closes on a tap outside or Back, so a toll is never added or dropped by accident.
private val modal = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)

@Composable
private fun CalculatingTollsDialog(onSkip: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = modal,
        modifier = Modifier.testTag("toll-calculating"),
        title = { Text("Calculating tolls") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(32.dp))
                Spacer(Modifier.width(16.dp))
                Text("Working out the tolls for this trip from the route driven…")
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onSkip) { Text("Skip") } },
    )
}

@Composable
private fun ReviewTollsDialog(review: TollStatus.Review, onAdd: () -> Unit, onSkip: () -> Unit) {
    val count = review.tolls.size
    AlertDialog(
        onDismissRequest = {},
        properties = modal,
        modifier = Modifier.testTag("toll-review"),
        title = { Text(if (count == 1) "Toll found" else "$count tolls found") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                review.tolls.forEachIndexed { i, toll ->
                    TollRow(toll.name, toll.amount, bold = false, tag = "toll-review-line:$i")
                }
                HorizontalDivider()
                TollRow("Total tolls", review.total, bold = true, tag = "toll-review-total")
                Text(
                    "TfNSW estimate. You can still remove any toll from the trip summary after adding.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onAdd, modifier = Modifier.testTag("toll-review-add")) {
                Text(if (count == 1) "Add toll" else "Add tolls")
            }
        },
        dismissButton = {
            TextButton(onClick = onSkip, modifier = Modifier.testTag("toll-review-skip")) { Text("Don't add") }
        },
    )
}

@Composable
private fun TollRow(label: String, amount: Money, bold: Boolean, tag: String) {
    val weight = if (bold) FontWeight.Bold else null
    Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontWeight = weight, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text(amount.toString(), fontWeight = weight)
    }
}

@Preview
@Composable
private fun CalculatingTollsPreview() {
    TaxiMeterTheme { TollDialogs(TollStatus.Checking, onAddTolls = {}, onSkipTolls = {}) }
}

@Preview
@Composable
private fun ReviewTollsPreview() {
    TaxiMeterTheme {
        TollDialogs(
            TollStatus.Review(
                listOf(
                    TollCharge(listOf("Sydney Harbour Tunnel"), Money(450)),
                    TollCharge(listOf("Eastern Distributor"), Money(946)),
                ),
            ),
            onAddTolls = {},
            onSkipTolls = {},
        )
    }
}
