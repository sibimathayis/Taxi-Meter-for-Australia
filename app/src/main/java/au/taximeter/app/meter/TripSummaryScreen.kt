package au.taximeter.app.meter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import au.taximeter.app.ui.theme.TaxiMeterTheme
import au.taximeter.fare.Charge
import au.taximeter.fare.Fare
import au.taximeter.fare.Money
import au.taximeter.fare.fees.FixedFare
import au.taximeter.fare.summary.Extra
import au.taximeter.fare.summary.ExtraKind
import au.taximeter.fare.summary.SummaryLine
import au.taximeter.fare.summary.TripSummary
import au.taximeter.fare.summary.parseDollars
import au.taximeter.fare.trip.CompletedTrip
import java.time.Instant

/**
 * Shown when the driver presses Stop: the fare breakdown, government levies, extras the driver adds by hand (tolls,
 * booking fees) and the total to collect.
 */
@Composable
fun TripSummaryScreen(
    summary: TripSummary,
    onAddExtra: (kind: ExtraKind, amount: Money, note: String) -> Unit,
    onRemoveExtra: (index: Int) -> Unit,
    onNewTrip: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shares a receipt for this trip (KAN-29), or null to hide the button. */
    onShareReceipt: (() -> Unit)? = null,
    /** A line about the automatic toll lookup, such as "Checking tolls…", or null to show nothing. */
    tollNote: String? = null,
    /** A fixed fare this trip qualifies for (KAN-32), or null. */
    fixedFare: FixedFare? = null,
    /** Charges the fixed fare, at the maxi-taxi price if true. */
    onUseFixedFare: (maxiTaxi: Boolean) -> Unit = {},
    /** Charges the meter instead of the fixed fare. */
    onUseMeteredFare: () -> Unit = {},
    /** Opens the trip's route on a map (KAN-35), or null to hide the button. */
    onViewRoute: (() -> Unit)? = null,
    /** Opens the fare report for a complaint (KAN-37), or null to hide the button. */
    onFareReport: (() -> Unit)? = null,
    /** The driver's receipt: what was charged, the taxi and a photo (KAN-34). */
    passengerSection: @Composable () -> Unit = {},
) {
    val trip = summary.trip
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Text("Trip summary", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("status"))
        Text(
            "${formatKm(trip.distanceKm)} · ${formatElapsed(trip.meteredMillis)} · ${summary.tariff}",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (trip.gpsGaps > 0) {
            Text(
                "Includes ${formatKm(trip.gapDistanceKm)} filled in where GPS was lost " +
                    "(${trip.gpsGaps} ${if (trip.gpsGaps == 1) "time" else "times"}, such as tunnels)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("gps-gaps"),
            )
        }

        val charged = summary.fixedFare
        if (charged != null) {
            Spacer(Modifier.height(16.dp))
            AmountRow(charged.label, charged.amount, bold = true, tag = "fixed-fare")
            Text(
                "Includes tolls, the airport fee and government levies.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (fixedFare != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !charged.maxiTaxi,
                        onClick = { onUseFixedFare(false) },
                        label = { Text("Standard ${fixedFare.standard}") },
                    )
                    FilterChip(
                        selected = charged.maxiTaxi,
                        onClick = { onUseFixedFare(true) },
                        label = { Text("Maxi-taxi ${fixedFare.maxi}") },
                        modifier = Modifier.testTag("fixed-fare-maxi"),
                    )
                }
            }
            TextButton(onClick = onUseMeteredFare, modifier = Modifier.testTag("use-metered")) {
                Text("Charge the metered fare instead")
            }
            Spacer(Modifier.height(8.dp))
            Text("Meter reading (not charged)", style = MaterialTheme.typography.titleSmall)
        } else if (fixedFare != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { onUseFixedFare(false) },
                modifier = Modifier.fillMaxWidth().testTag("use-fixed"),
            ) { Text("Charge ${fixedFare.name} ${fixedFare.standard} instead") }
        }

        Spacer(Modifier.height(16.dp))
        summary.meteredLines.forEach { LineRow(it) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        AmountRow("Metered fare", summary.meteredFare, bold = true, tag = "metered")

        if (charged == null && summary.levyLines.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            summary.levyLines.forEachIndexed { index, line ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(line.label, modifier = Modifier.weight(1f))
                    Text(line.amount.toString(), modifier = Modifier.testTag("levy$index"))
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Extras", style = MaterialTheme.typography.titleMedium)
        tollNote?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("tollNote"))
        }
        if (summary.extras.isEmpty()) {
            Text("None added", style = MaterialTheme.typography.bodyMedium)
        }
        summary.extraLines.forEachIndexed { index, line ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.label, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRemoveExtra(index) }) { Text("Remove") }
                Text(line.amount.toString(), modifier = Modifier.testTag("extra$index"))
            }
        }
        AddExtra(onAddExtra)

        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Total", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            Text(
                summary.total.toString(),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("total"),
            )
        }

        Spacer(Modifier.height(24.dp))
        if (onViewRoute != null) {
            OutlinedButton(
                onClick = onViewRoute,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag("view-route"),
            ) { Text("View route on map", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(24.dp))
        }
        passengerSection()
        Spacer(Modifier.height(24.dp))
        if (onFareReport != null) {
            OutlinedButton(
                onClick = onFareReport,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag("fare-report"),
            ) { Text("Fare report for a complaint", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(12.dp))
        }
        if (onShareReceipt != null) {
            OutlinedButton(
                onClick = onShareReceipt,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag("share-receipt"),
            ) { Text("Share trip", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(12.dp))
        }
        Button(onClick = onNewTrip, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Text("New trip", style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** Kind chips, an amount and an optional note, with an Add button. */
@Composable
private fun AddExtra(onAddExtra: (ExtraKind, Money, String) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(ExtraKind.TOLL) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun add() {
        val amount = parseDollars(amountText)
        error = when {
            amount == null -> "Enter an amount in dollars, for example 7.50"
            amount <= Money.ZERO -> "Enter an amount above \$0.00"
            amount > Extra.MAX_EXTRA -> "An extra can't be more than ${Extra.MAX_EXTRA}"
            else -> null
        }
        if (error == null && amount != null) {
            onAddExtra(kind, amount, note)
            amountText = ""
            note = ""
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExtraKind.entries.forEach {
            FilterChip(selected = kind == it, onClick = { kind = it }, label = { Text(it.label) })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it; error = null },
            label = { Text("Amount \$") },
            singleLine = true,
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.weight(1f).testTag("extraAmount"),
        )
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text(if (kind == ExtraKind.OTHER) "What for" else "Note (optional)") },
            singleLine = true,
            modifier = Modifier.weight(1.4f),
        )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    OutlinedButton(onClick = { add() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("Add extra")
    }
}

/** The line shown on the summary for the automatic toll lookup. */
fun TollStatus.message(): String? = when (this) {
    TollStatus.Off -> null
    TollStatus.Checking -> "Checking tolls for this trip…"
    is TollStatus.Added ->
        if (count > 1) {
            "$count tolls added automatically from the route (TfNSW estimate). Remove any that are wrong."
        } else {
            "Toll added automatically from the route (TfNSW estimate). Remove it if it's wrong."
        }
    is TollStatus.Review -> "Tolls found. Check them before they're added."
    TollStatus.Skipped -> "Tolls not added. Add any toll by hand."
    TollStatus.NoTolls -> "No toll roads found on this trip."
    is TollStatus.Failed -> "Couldn't work out tolls: $reason. Add any toll by hand."
}

@Composable
private fun LineRow(line: SummaryLine) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(line.label)
            line.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Text(line.amount.toString())
    }
}

@Composable
private fun AmountRow(label: String, amount: Money, bold: Boolean, tag: String) {
    val weight = if (bold) FontWeight.Bold else null
    Row {
        Text(label, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(amount.toString(), fontWeight = weight, modifier = Modifier.testTag(tag))
    }
}

@Preview(showBackground = true, heightDp = 800)
@Composable
private fun TripSummaryPreview() {
    val trip = CompletedTrip(
        startedAt = Instant.parse("2026-12-04T12:00:00Z"),
        endedAt = Instant.parse("2026-12-04T12:14:00Z"),
        areaName = "Urban",
        fare = Fare(
            hiringCharge = Money(517),
            extraCharges = listOf(Charge("Peak time hiring charge", Money(265))),
            distanceCharge = Money(1_240),
            waitingCharge = Money(226),
            distanceRateId = "night",
        ),
        distanceKm = 4.1,
        chargedDistanceKm = 4.0,
        waitingSeconds = 120.0,
        meteredMillis = 840_000,
        levies = listOf(Charge("NSW Government levy", Money(132))),
    )
    TaxiMeterTheme {
        TripSummaryScreen(
            summary = TripSummary(trip).withExtra(Extra(ExtraKind.TOLL, Money(1_007), "Harbour Tunnel")),
            onAddExtra = { _, _, _ -> },
            onRemoveExtra = {},
            onNewTrip = {},
        )
    }
}
