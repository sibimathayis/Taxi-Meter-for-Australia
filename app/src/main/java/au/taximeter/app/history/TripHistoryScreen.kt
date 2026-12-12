package au.taximeter.app.history

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import au.taximeter.app.meter.formatElapsed
import au.taximeter.app.meter.formatKm
import au.taximeter.app.ui.theme.TaxiMeterTheme
import au.taximeter.fare.Money
import au.taximeter.fare.history.LineKind
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.RecordLine
import au.taximeter.fare.history.TripRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Loads and changes the saved trips for [TripHistoryScreen]. */
class TripHistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val store = TripHistoryStore.get(application)
    val history = store.history

    init {
        viewModelScope.launch(Dispatchers.IO) { store.load() }
    }

    fun delete(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { store.delete(id) }
    }
}

/** Trip history (KAN-28), wired to its [TripHistoryViewModel]. */
@Composable
fun TripHistoryRoute(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Extra actions for an opened trip, such as sharing a receipt. */
    tripActions: @Composable (TripRecord) -> Unit = {},
    /** Extra content for an opened trip, such as the driver's receipt (KAN-34). */
    tripDetails: @Composable (TripRecord) -> Unit = {},
    /** Extra buttons next to Done. */
    headerActions: @Composable () -> Unit = {},
    viewModel: TripHistoryViewModel = viewModel(),
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    TripHistoryScreen(
        trips = history?.trips,
        notes = history?.notes.orEmpty(),
        onDelete = viewModel::delete,
        onClose = onClose,
        tripActions = tripActions,
        tripDetails = tripDetails,
        headerActions = headerActions,
        modifier = modifier,
    )
}

/** The list of past trips, newest first. Tapping a trip shows its fare breakdown. */
@Composable
fun TripHistoryScreen(
    trips: List<TripRecord>?,
    onDelete: (id: Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the passenger recorded about each trip, by trip id. */
    notes: Map<Long, PassengerNotes> = emptyMap(),
    tripActions: @Composable (TripRecord) -> Unit = {},
    tripDetails: @Composable (TripRecord) -> Unit = {},
    headerActions: @Composable () -> Unit = {},
) {
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf<Long?>(null) }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Trip history", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            headerActions()
            TextButton(onClick = onClose, modifier = Modifier.testTag("close")) { Text("Done") }
        }
        when {
            trips == null -> Text("Loading…")
            trips.isEmpty() -> Text(
                "No trips yet. Finished trips are saved here on this device.",
                modifier = Modifier.testTag("history-empty"),
            )
            else -> {
                val total = trips.fold(Money.ZERO) { sum, t -> sum + t.total }
                Text(
                    "${trips.size} ${if (trips.size == 1) "trip" else "trips"} · $total in total",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                ) {
                    items(trips, key = { it.id }) { trip ->
                        TripCard(
                            trip = trip,
                            charged = notes[trip.id]?.charged,
                            open = trip.id == openId,
                            onClick = { openId = if (openId == trip.id) null else trip.id },
                            onDelete = { confirmDelete = trip.id },
                            actions = { tripActions(trip) },
                            details = { tripDetails(trip) },
                        )
                    }
                }
            }
        }
    }

    confirmDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this trip?") },
            text = { Text("It will be removed from the trip history on this device.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; onDelete(id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TripCard(
    trip: TripRecord,
    charged: Money?,
    open: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    actions: @Composable () -> Unit,
    details: @Composable () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("trip:${trip.id}")) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(formatTripTime(trip), style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${formatKm(trip.distanceKm)} · ${formatElapsed(trip.meteredMillis)} · ${trip.region}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(trip.total.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    // What the driver charged, in red when it is more than this app worked out (KAN-34).
                    if (charged != null) {
                        Text(
                            "charged $charged",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (charged > trip.total) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("charged:${trip.id}"),
                        )
                    }
                }
            }
            if (open) {
                Text(trip.tariff, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                if (trip.fixedFareLines.isNotEmpty()) LineList(trip.fixedFareLines)
                if (trip.meteredLines.isNotEmpty()) LineList(trip.meteredLines)
                if (trip.levyLines.isNotEmpty()) LineList(trip.levyLines)
                if (trip.extraLines.isNotEmpty()) LineList(trip.extraLines)
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                AmountRow("Total", trip.total, bold = true)
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                details()
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    actions()
                    TextButton(onClick = onDelete, modifier = Modifier.testTag("delete")) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun LineList(lines: List<RecordLine>) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    lines.forEach { line ->
        AmountRow(if (line.detail != null) "${line.label} (${line.detail})" else line.label, line.amount)
    }
}

@Composable
private fun AmountRow(label: String, amount: Money, bold: Boolean = false) {
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(amount.toString(), fontWeight = weight)
    }
}

private val tripTimeFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a")

/** For example `Sat 12 Dec 2026, 9:30 pm`, in the phone's time zone. */
fun formatTripTime(trip: TripRecord): String = trip.startInstant.atZone(ZoneId.systemDefault()).format(tripTimeFormat)

@Preview(showBackground = true, heightDp = 640)
@Composable
private fun TripHistoryPreview() {
    TaxiMeterTheme {
        TripHistoryScreen(
            trips = listOf(
                TripRecord(
                    id = 1, startedAt = "2026-12-12T09:00:00Z", endedAt = "2026-12-12T09:15:00Z",
                    region = "NSW · Urban", tariff = "Urban, day rate", distanceKm = 10.0, meteredMillis = 900_000,
                    lines = listOf(
                        RecordLine(LineKind.METERED, "Flagfall", 517),
                        RecordLine(LineKind.METERED, "Distance", 2610, "10.00 km"),
                        RecordLine(LineKind.LEVY, "NSW Government levy", 132),
                    ),
                    totalCents = 3259,
                ),
            ),
            onDelete = {}, onClose = {},
        )
    }
}
