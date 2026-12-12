package au.taximeter.app.receipt

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.taximeter.app.history.TripHistoryStore
import au.taximeter.fare.Money
import au.taximeter.fare.history.PassengerNotes
import au.taximeter.fare.receipt.Receipt
import au.taximeter.fare.report.FareCheck
import au.taximeter.fare.report.Verdict
import au.taximeter.fare.summary.parseDollars
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The driver's receipt for trip [tripId] (KAN-34): what the driver charged compared with the
 * [calculated] fare, the taxi's plate, company and driver, and a photo of the receipt taken with the
 * camera or picked from the phone. Saved with the trip in the trip history.
 */
@Composable
fun PassengerNotesSection(tripId: Long, calculated: Money, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { TripHistoryStore.get(context) }
    val history by store.history.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { store.load() } }

    val loaded = history != null
    val notes = history?.notesFor(tripId) ?: PassengerNotes()
    var error by remember { mutableStateOf<String?>(null) }
    var viewPhoto by rememberSaveable { mutableStateOf(false) }

    fun update(change: (PassengerNotes) -> PassengerNotes) {
        scope.launch(Dispatchers.IO) { runCatching { store.updateNotes(tripId, change) } }
    }

    // The camera app writes straight into the file named here; it is only kept if the photo was taken.
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val name = pendingPhoto
        pendingPhoto = null
        if (name != null) {
            if (taken && store.photoFile(name).length() > 0) {
                update { it.copy(receiptPhoto = name) }
            } else {
                store.photoFile(name).delete()
            }
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val name = newPhotoName(tripId)
                val file = store.photoFile(name)
                val copied = runCatching {
                    store.photoDir.mkdirs()
                    context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                }.isSuccess
                if (copied) {
                    store.updateNotes(tripId) { it.copy(receiptPhoto = name) }
                } else {
                    file.delete()
                    error = "Couldn't read that photo"
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text("Driver's receipt", style = MaterialTheme.typography.titleMedium)
        Text(
            "Enter what the taxi charged and keep a photo of the receipt, to check the fare and report it if it's wrong.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        notes.charged?.let { charged -> ChargedComparison(charged, calculated) }

        // Fields start from what is saved, once the history has loaded.
        var chargedText by rememberSaveable(tripId, loaded) { mutableStateOf(notes.charged?.let(::dollarsText) ?: "") }
        var plate by rememberSaveable(tripId, loaded) { mutableStateOf(notes.taxiPlate) }
        var company by rememberSaveable(tripId, loaded) { mutableStateOf(notes.company) }
        var driver by rememberSaveable(tripId, loaded) { mutableStateOf(notes.driver) }
        var chargedError by remember { mutableStateOf<String?>(null) }

        OutlinedTextField(
            value = chargedText,
            onValueChange = { chargedText = it; chargedError = null },
            label = { Text("Fare the driver charged \$") },
            singleLine = true,
            isError = chargedError != null,
            supportingText = if (chargedError != null) {
                { Text(chargedError ?: "") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("charged"),
        )
        Field("Taxi number plate", plate, "taxi-plate") { plate = it }
        Field("Taxi company", company, "taxi-company") { company = it }
        Field("Driver name or ID", driver, "taxi-driver") { driver = it }

        val changed = chargedText.trim() != (notes.charged?.let(::dollarsText) ?: "") ||
            plate.trim() != notes.taxiPlate || company.trim() != notes.company || driver.trim() != notes.driver
        OutlinedButton(
            enabled = loaded && changed,
            onClick = {
                val charged = if (chargedText.isBlank()) null else parseDollars(chargedText)
                if (chargedText.isNotBlank() && charged == null) {
                    chargedError = "Enter an amount in dollars, for example 45.50"
                } else {
                    update {
                        it.copy(
                            taxiPlate = plate.trim(),
                            company = company.trim(),
                            driver = driver.trim(),
                            chargedCents = charged?.cents,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("save-notes"),
        ) { Text(if (changed || !loaded) "Save details" else "Details saved") }

        val photoFile = notes.receiptPhoto?.let { store.photoFile(it) }
        val thumbnail = rememberPhoto(photoFile, maxSize = 720)
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = "Photo of the driver's receipt. Tap to enlarge.",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .padding(top = 12.dp)
                    .clickable { viewPhoto = true }
                    .testTag("receipt-photo"),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            OutlinedButton(
                onClick = {
                    error = null
                    val name = newPhotoName(tripId)
                    store.photoDir.mkdirs()
                    pendingPhoto = name
                    try {
                        takePicture.launch(receiptsUri(context, store.photoFile(name)))
                    } catch (e: ActivityNotFoundException) {
                        pendingPhoto = null
                        error = "No camera app found. Choose a photo instead."
                    }
                },
                modifier = Modifier.weight(1f).testTag("take-photo"),
            ) { Text(if (photoFile == null) "Take photo" else "Retake") }
            OutlinedButton(
                onClick = {
                    error = null
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.weight(1f).testTag("choose-photo"),
            ) { Text("Choose photo") }
        }
        if (photoFile != null) {
            TextButton(onClick = { update { it.copy(receiptPhoto = null) } }, modifier = Modifier.testTag("remove-photo")) {
                Text("Remove photo")
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

        if (viewPhoto && photoFile != null) {
            PhotoViewer(photoFile, onDismiss = { viewPhoto = false })
        }
    }
}

/**
 * "Charged by driver $45.00" and how that compares with the fare this app worked out. Red only when
 * it is more than the usual difference between GPS and a taxi meter (KAN-37).
 */
@Composable
fun ChargedComparison(charged: Money, calculated: Money) {
    val check = FareCheck(calculated, charged)
    val over = check.verdict == Verdict.OVERCHARGED
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Text("Charged by driver", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(charged.toString(), fontWeight = FontWeight.Bold, modifier = Modifier.testTag("charged-amount"))
    }
    Text(
        Receipt.differenceText(charged, calculated),
        color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("charged-difference"),
    )
    Text(
        when (check.verdict) {
            Verdict.OVERCHARGED -> "That's more than GPS differences explain. Use Fare report to complain."
            Verdict.AS_EXPECTED -> "Within the usual difference between GPS and a taxi meter (up to ${check.tolerance})."
            else -> ""
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The receipt photo filling the screen; pinch to zoom, tap outside the photo or Back to close. */
@Composable
private fun PhotoViewer(file: File, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val photo = rememberPhoto(file, maxSize = 2048)
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val zoom = rememberTransformableState { zoomChange, panChange, _ ->
            scale = (scale * zoomChange).coerceIn(1f, 6f)
            offset = if (scale == 1f) Offset.Zero else offset + panChange
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss),
        ) {
            if (photo != null) {
                Image(
                    bitmap = photo,
                    contentDescription = "Photo of the driver's receipt",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .transformable(zoom)
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                )
            }
        }
    }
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

/** Loads [file] off the main thread, scaled down to about [maxSize] pixels and turned upright. */
@Composable
private fun rememberPhoto(file: File?, maxSize: Int): ImageBitmap? {
    var bitmap by remember(file?.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file?.path, maxSize) {
        bitmap = file?.let { withContext(Dispatchers.IO) { loadPhoto(it, maxSize) } }
    }
    return bitmap
}

private fun loadPhoto(file: File, maxSize: Int): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return@runCatching null
    val degrees = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val upright = if (degrees == 0f) {
        bitmap
    } else {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }
    upright.asImageBitmap()
}.getOrNull()

private fun newPhotoName(tripId: Long) = "$tripId-${System.currentTimeMillis()}.jpg"

/** For example `45.50`, for the amount field. */
private fun dollarsText(amount: Money): String = amount.toString().removePrefix("$")
