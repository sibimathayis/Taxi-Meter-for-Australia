package au.taximeter.app.receipt

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.history.TripRecord
import au.taximeter.fare.receipt.Receipt
import java.io.File
import java.time.ZoneId

/** A content URI other apps can read for [file], which must be in `files/receipts/`. */
fun receiptsUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/**
 * Opens the Android share sheet with a record of [trip]: the fare this app calculated, the taxi
 * details and what the driver charged from the passenger's [notes], and the receipt photo attached
 * if there is one. Plain text in the message body, so it can go by email, SMS or any other app.
 */
fun shareReceipt(context: Context, trip: TripRecord, notes: PassengerNotes = PassengerNotes()) {
    val receipt = Receipt.of(trip, notes, ZoneId.systemDefault())
    val photo = notes.receiptPhoto
        ?.let { TripHistoryStore.get(context).photoFile(it) }
        ?.takeIf { it.exists() }
        ?.let { receiptsUri(context, it) }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = if (photo != null) "image/jpeg" else "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, receipt.subject)
        putExtra(Intent.EXTRA_TEXT, receipt.text)
        if (photo != null) {
            putExtra(Intent.EXTRA_STREAM, photo)
            clipData = ClipData.newRawUri("Receipt photo", photo)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val chooser = Intent.createChooser(send, "Share trip")
    if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        // No app can share; nothing else to do.
    }
}
