package au.taximeter.app.report

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.app.receipt.receiptsUri
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.report.ComplaintChannel
import au.taximeter.fare.report.ComplaintChannels
import au.taximeter.fare.report.FareCheck
import au.taximeter.fare.report.FareReport
import au.taximeter.fare.report.ReportIssue
import au.taximeter.fare.report.Verdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Makes a fare report for [trip] (KAN-37): the passenger ticks what happened and adds a note, and the
 * app writes a PDF comparing the charged fare with its own, with the trip, taxi, route and receipt
 * photo, then opens the share sheet. Also shows how to lodge the complaint in the trip's state.
 */
@Composable
fun FareReportDialog(trip: TripRecord, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { TripHistoryStore.get(context) }
    val history by store.history.collectAsStateWithLifecycle()
    val notes = history?.notesFor(trip.id)
    val channel = remember(trip.id) { ComplaintChannels.forState(FareReport.stateOf(trip)) }
    val check = FareCheck(trip.total, notes?.charged)
    val scope = rememberCoroutineScope()

    var issues by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var description by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fare report") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    check.headline(),
                    fontWeight = FontWeight.Bold,
                    color = if (check.verdict == Verdict.OVERCHARGED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("report-headline"),
                )
                if (notes?.charged == null) {
                    Text(
                        "Enter the fare charged under Driver's receipt first, so the report can compare it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text("What happened (optional)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                ReportIssue.entries.forEach { issue ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = issue.name in issues,
                            onCheckedChange = { on -> issues = if (on) issues + issue.name else issues - issue.name },
                            modifier = Modifier.testTag("issue:${issue.name}"),
                        )
                        Text(issue.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Anything else") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().testTag("report-description"),
                )
                ChannelInfo(channel)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && history != null,
                onClick = {
                    working = true
                    error = null
                    scope.launch {
                        val pdf = runCatching {
                            withContext(Dispatchers.IO) {
                                writeReport(context, store, trip, issues.map(ReportIssue::valueOf).toSet(), description)
                            }
                        }
                        working = false
                        pdf.onSuccess { (file, subject) -> sharePdf(context, file, subject) }
                            .onFailure { error = "Couldn't make the report: ${it.message ?: it.javaClass.simpleName}" }
                    }
                },
                modifier = Modifier.testTag("make-report"),
            ) { Text(if (working) "Making PDF…" else "Share PDF") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Who to report to in the trip's state, with buttons to call, email or open the form. */
@Composable
private fun ChannelInfo(channel: ComplaintChannel) {
    val context = LocalContext.current
    Text("How to report it", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
    Text(channel.regulator, style = MaterialTheme.typography.bodyMedium)
    channel.steps.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
    channel.phone?.let { phone ->
        OutlinedButton(
            onClick = { open(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.replace(" ", "")))) },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("call-regulator"),
        ) { Text("Call ${channel.phoneLabel ?: ""} $phone".replace("  ", " ")) }
    }
    channel.url?.let { url ->
        OutlinedButton(
            onClick = { open(context, Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
            modifier = Modifier.fillMaxWidth().testTag("open-form"),
        ) { Text("Open the complaint page") }
    }
    channel.email?.let { email ->
        OutlinedButton(
            onClick = { open(context, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email"))) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Email $email") }
    }
}

/** Builds the report and writes the PDF. Returns the file and an email subject. */
private fun writeReport(
    context: Context,
    store: TripHistoryStore,
    trip: TripRecord,
    issues: Set<ReportIssue>,
    description: String,
): Pair<File, String> {
    val notes = store.load().notesFor(trip.id)
    val route = store.loadRoute(trip.id)
    val photo = notes.receiptPhoto?.let { store.photoFile(it) }?.takeIf { it.exists() }
    val report = FareReport.build(
        trip = trip,
        notes = notes,
        route = route,
        zone = ZoneId.systemDefault(),
        generatedAt = Instant.now(),
        pickUpAddress = route?.start?.let { address(context, it.lat, it.lon) },
        dropOffAddress = route?.end?.let { address(context, it.lat, it.lon) },
        issues = issues,
        description = description,
        hasPhoto = photo != null,
    )
    val file = File(File(context.cacheDir, "shared"), "taxi-fare-report-${trip.id}.pdf")
    FareReportPdf.write(report, route, photo, file)
    return file to report.subject
}

/** The street address at a position, from the phone's geocoder, or null if it has none or is offline. */
@Suppress("DEPRECATION") // The listener form needs API 33; this runs off the main thread.
private fun address(context: Context, lat: Double, lon: Double): String? = runCatching {
    if (!Geocoder.isPresent()) return@runCatching null
    Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull()?.getAddressLine(0)
}.getOrNull()

private fun sharePdf(context: Context, file: File, subject: String) {
    val uri = receiptsUri(context, file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, subject)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    open(context, Intent.createChooser(send, "Share fare report"))
}

private fun open(context: Context, intent: Intent) {
    if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        // Nothing on the phone can do this.
    }
}
