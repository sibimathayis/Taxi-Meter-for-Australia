package au.taximeter.app.rates

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import au.taximeter.app.ui.theme.TaxiMeterTheme
import au.taximeter.fare.tariff.EditableAmount
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The Fare settings screen, wired to its [FareSettingsViewModel] and the system file picker. */
@Composable
fun FareSettingsRoute(onClose: () -> Unit, modifier: Modifier = Modifier, viewModel: FareSettingsViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::import)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::export)
    }
    BackHandler(onBack = onClose)
    FareSettingsScreen(
        state = state,
        onEdit = viewModel::edit,
        onSave = viewModel::save,
        onDiscard = viewModel::discardEdits,
        onReset = viewModel::resetToBuiltIn,
        // Some file managers label JSON files as plain text or octet-stream.
        onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        onExport = { exportLauncher.launch("taxi-rates-${state.region.state.lowercase()}.json") },
        regions = viewModel.allRegions,
        onSelectRegion = viewModel::selectRegion,
        onDismissMessage = viewModel::messageShown,
        onClose = onClose,
        modifier = modifier,
    )
}

/** The Fare settings screen itself, with no Android dependencies, so it can be previewed and tested. */
@Composable
fun FareSettingsScreen(
    state: FareSettingsState,
    onEdit: (key: String, value: String) -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onReset: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onDismissMessage: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    regions: List<FareRegion> = emptyList(),
    onSelectRegion: (FareRegion) -> Unit = {},
) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var pickRegion by rememberSaveable { mutableStateOf(false) }
    val invalid = state.invalidKeys

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Fare settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose, modifier = Modifier.testTag("close")) { Text("Done") }
        }
        OutlinedButton(
            onClick = { pickRegion = true },
            enabled = regions.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("fare-area"),
        ) { Text("Fare area: ${state.region.label}") }
        Text(
            text = statusText(state),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("rates-status"),
        )
        state.message?.let {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
                    Text(it, modifier = Modifier.weight(1f).testTag("rates-message"))
                    TextButton(onClick = onDismissMessage) { Text("OK") }
                }
            }
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val groups = state.amounts.groupBy { it.group }
            groups.forEach { (group, amounts) ->
                item(key = "group-$group") {
                    Text(group, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                }
                items(amounts, key = { it.key }) { amount ->
                    AmountField(amount, state.valueOf(amount), amount.key in invalid) { onEdit(amount.key, it) }
                }
            }
            item(key = "source") {
                Text(
                    text = "Source: ${state.source}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }

        if (state.edits.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                OutlinedButton(onClick = onDiscard, modifier = Modifier.weight(1f)) { Text("Discard") }
                Button(
                    onClick = onSave,
                    enabled = state.hasChanges && invalid.isEmpty(),
                    modifier = Modifier.weight(1f).testTag("save"),
                ) { Text("Save rates") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import") }
                OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Export") }
                OutlinedButton(
                    onClick = { confirmReset = true },
                    enabled = state.isCustom,
                    modifier = Modifier.weight(1f).testTag("reset"),
                ) { Text("Reset") }
            }
        }
    }

    if (pickRegion) {
        AlertDialog(
            onDismissRequest = { pickRegion = false },
            title = { Text("Fare area") },
            text = {
                LazyColumn {
                    items(regions, key = { "${it.state}/${it.area}" }) { region ->
                        TextButton(
                            onClick = { pickRegion = false; onSelectRegion(region) },
                            modifier = Modifier.fillMaxWidth().testTag("region:${region.state}/${region.area}"),
                        ) {
                            Text(
                                text = if (region == state.region) "✓ ${region.label}" else region.label,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickRegion = false }) { Text("Cancel") } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset fares?") },
            text = { Text("Your changes will be removed and the rates built into the app will be used from the next trip.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; onReset() }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AmountField(amount: EditableAmount, value: String, isError: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(amount.label) },
        prefix = { Text("$") },
        isError = isError,
        supportingText = { if (isError) Text("Enter an amount such as 2.61") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag("amount:${amount.key}"),
    )
}

private val savedFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")

private fun statusText(state: FareSettingsState): String {
    val saved = state.savedAt?.atZone(ZoneId.systemDefault())?.format(savedFormat)
    return when {
        !state.isCustom -> "Using the rates built into the app. Changes apply from the next trip."
        saved != null -> "Using your own rates, saved $saved. Changes apply from the next trip."
        else -> "Using your own rates. Changes apply from the next trip."
    }
}

@Preview(showBackground = true, heightDp = 640)
@Composable
private fun FareSettingsPreview() {
    TaxiMeterTheme {
        FareSettingsScreen(
            state = FareSettingsState(
                amounts = listOf(
                    EditableAmount("areas.urban.hiringCharge", "Urban", "Flagfall", "5.17"),
                    EditableAmount("areas.urban.distanceRates.day.0.perKm", "Urban", "Day rate per km", "2.61"),
                    EditableAmount("levies.0.amount", "Fees", "NSW Government levy", "1.32"),
                ),
                edits = mapOf("areas.urban.hiringCharge" to "5.50"),
                source = "Transport for NSW",
            ),
            onEdit = { _, _ -> }, onSave = {}, onDiscard = {}, onReset = {}, onImport = {}, onExport = {},
            onDismissMessage = {}, onClose = {},
        )
    }
}
