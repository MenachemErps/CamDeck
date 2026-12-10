@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.view.Surface as DisplaySurface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.kiosk.KioskHelper
import app.camdeck.rip.JobStage
import app.camdeck.rip.Names
import app.camdeck.rip.PhotoPrep
import app.camdeck.rip.RipEdit
import app.camdeck.rip.RipJob
import app.camdeck.rip.RipPrefs
import app.camdeck.rip.RipRunner
import app.camdeck.rip.RipUsb
import app.camdeck.util.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private fun Context.ripActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** A small picture from JPEG bytes, decoded off the main thread. */
@Composable
private fun rememberJpeg(bytes: ByteArray?, maxSide: Int): ImageBitmap? {
    val img by produceState<ImageBitmap?>(null, bytes, maxSide) {
        value = if (bytes == null) null else withContext(Dispatchers.IO) {
            try {
                val (w, h) = PhotoPrep.bounds(bytes)
                var sample = 1
                while (maxOf(w, h) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    return img
}

/**
 * Rip CDs: 1. a photo of the case (optional), 2. the drive and the disc, 3. every disc with its progress. Ripping and saving run in
 * the background (RipRunner and its service), so this screen can be closed at any time.
 */
@Composable
fun RipDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 300) { onDismiss() }
    val jobs by RipRunner.jobs.collectAsState()
    val photo by RipRunner.photo.collectAsState()
    val busy by RipRunner.busy.collectAsState()
    val dest by RipPrefs.dest.collectAsState()
    var message by remember { mutableStateOf("") }
    var usbNote by remember { mutableStateOf("") }
    var camera by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var permTick by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<String?>(null) }
    val thumb = rememberJpeg(photo, 360)

    val drives by produceState(emptyList<RipUsb.DriveInfo>(), permTick) {
        while (true) {
            value = RipUsb.list(context)
            delay(2000)
        }
    }
    val drive = drives.firstOrNull { it.id == picked } ?: drives.firstOrNull()

    fun usePhoto(read: () -> ByteArray) {
        reading = true
        message = ""
        scope.launch {
            try {
                RipRunner.setPhoto(withContext(Dispatchers.IO) { read() })
            } catch (e: Exception) {
                EventLog.log("Rip", "Photo failed: " + e.javaClass.simpleName)
                message = "The photo couldn't be read. Try again."
            } finally {
                reading = false
            }
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppState.touch()
        if (granted) camera = true else message = "Camera access wasn't allowed. Use Choose photo, or allow it in Android Settings \u2192 Apps \u2192 CamDeck."
    }
    fun openCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        AppState.suppressUntil = 0L
        AppState.touch()
        if (uri != null) {
            usePhoto {
                val f = File(File(context.cacheDir, "capture").apply { mkdirs() }, "rip_pick.jpg")
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException("The photo couldn't be opened.")
                input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                PhotoPrep.upright(f).also { f.delete() }
            }
        }
    }
    fun choosePhoto() {
        // Leaving CamDeck for the system picker: pause auto-return, and unpin if pinned (a pinned app can't open another app).
        AppState.suppressAutoReturn(10 * 60_000L)
        val a = context.ripActivity()
        if (a != null && KioskHelper.isInLockTask(a)) {
            try { a.stopLockTask() } catch (_: Exception) {}
        }
        try {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: Exception) {
            AppState.suppressUntil = 0L
            message = "No photo picker found on this tablet."
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).trackTouches(),
            shape = MaterialTheme.shapes.extraLarge, color = cs.surface, contentColor = cs.onSurface
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text("Rip CDs", style = MaterialTheme.typography.titleLarge)
                        Text("You can close this screen: ripping and saving carry on in the background.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close") }
                }
                Spacer(Modifier.height(6.dp))
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // ---- 1. photo
                    SettingsCard {
                        Text("1. Photo of the CD or its case (optional)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                        Hint(
                            "Take it before you put the disc in. It's used to find the album if the disc isn't recognised by itself, and as the cover if no " +
                                "official cover is found. The photo goes only to the AI service you set up, and only when the disc isn't recognised."
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (thumb != null) {
                                Image(thumb, "Photo of the next disc", Modifier.height(96.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FlowRowSimple(listOf<@Composable () -> Unit>(
                                    { Button(onClick = { openCamera() }, enabled = !reading) { Text(if (photo == null) "Take photo" else "Retake") } },
                                    { OutlinedButton(onClick = { choosePhoto() }, enabled = !reading) { Text("Choose photo") } },
                                    { if (photo != null) TextButton(onClick = { RipRunner.setPhoto(null) }) { Text("No photo") } },
                                ))
                                if (reading) Text("Preparing the photo\u2026", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }

                    // ---- 2. drive and disc
                    SettingsCard {
                        Text("2. Drive and disc", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                        if (drives.isEmpty()) {
                            Hint(
                                "No drive found. Plug the CD drive into the tablet's USB port. A SATA drive on a SATA-to-USB adapter needs its own power: " +
                                    "a powered USB hub that also charges the tablet is the easiest way."
                            )
                        } else {
                            if (drives.size > 1) {
                                FlowRowSimple(drives.map { dv ->
                                    @Composable {
                                        FilterChip(selected = dv.id == drive?.id, onClick = { picked = dv.id }, label = { Text(dv.label) })
                                    }
                                })
                            }
                            drive?.let { dv ->
                                Text(dv.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
                                when {
                                    dv.uasOnly -> Text(
                                        "This USB adapter only talks UAS, which CamDeck can't use. Try another adapter or cable.",
                                        style = MaterialTheme.typography.bodyMedium, color = cs.error
                                    )
                                    !dv.permitted -> {
                                        Text("CamDeck needs your permission to use this drive.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                                        Button(onClick = {
                                            usbNote = ""
                                            RipUsb.requestPermission(
                                                context, dv.device,
                                                onResult = { ok ->
                                                    permTick++
                                                    usbNote = if (ok) "" else "Access to the drive was refused. Press the button to ask again."
                                                },
                                                onNoAnswer = {
                                                    permTick++
                                                    usbNote = "Android hasn't answered, so no permission box may have appeared. Unplug the drive, plug it back in, " +
                                                        "and press the button again. If you tick \"Always open CamDeck for this USB device\" when Android asks, it remembers the drive."
                                                }
                                            )
                                        }, modifier = Modifier.padding(vertical = 6.dp)) { Text("Allow access to the drive") }
                                        if (usbNote.isNotBlank()) Text(usbNote, style = MaterialTheme.typography.bodySmall, color = Palette.Warn)
                                    }
                                    else -> Text("Ready.", style = MaterialTheme.typography.bodyMedium, color = Palette.Good)
                                }
                            }
                        }
                        Hint("Put the disc in, wait a moment for it to spin up, then press Start.")
                        Button(
                            enabled = drive != null && drive.permitted && !drive.uasOnly && !busy,
                            onClick = {
                                drive?.let { dv ->
                                    message = ""
                                    if (!RipRunner.start(context, dv.device, photo)) message = "A disc is already being read."
                                    AppState.touch()
                                }
                            }
                        ) { Text(if (busy) "Reading a disc\u2026" else "Start ripping") }
                        if (!dest.ready) {
                            Text(
                                "No network destination is set yet (Settings \u2192 Rip CDs). You can rip now; the files wait on the tablet until you set it.",
                                style = MaterialTheme.typography.bodySmall, color = Palette.Warn, modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodyMedium, color = cs.error, modifier = Modifier.padding(top = 6.dp))
                    }

                    // ---- 3. discs
                    Text("3. Discs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
                    if (jobs.isEmpty()) {
                        SettingsCard { Hint("Nothing yet. Every disc you rip shows up here with its progress.") }
                    } else {
                        jobs.sortedByDescending { it.created }.forEach { job -> key(job.id) { JobCard(job) } }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
    if (camera) {
        PhotoCameraDialog(
            onFile = { f ->
                camera = false
                usePhoto { PhotoPrep.upright(f).also { f.delete() } }
            },
            onFail = { m -> camera = false; message = m },
            onDismiss = { camera = false }
        )
    }
}

@Composable
private fun JobCard(job: RipJob) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var sure by remember(job.id) { mutableStateOf(false) }
    SettingsCard {
        Text(Bidi.ltrLine(job.title), style = MaterialTheme.typography.titleMedium, color = cs.onSurface, modifier = Modifier.padding(top = 6.dp))
        Text(
            Bidi.ltrLine(job.statusLine()), style = MaterialTheme.typography.bodyMedium,
            color = if (job.stage == JobStage.FAILED) cs.error else cs.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        when (job.stage) {
            JobStage.READING -> LinearProgressIndicator(Modifier.fillMaxWidth())
            JobStage.RIPPING -> LinearProgressIndicator(progress = { job.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            JobStage.UPLOADING -> LinearProgressIndicator(
                progress = { if (job.tracks.isEmpty()) 0f else job.tracksUploaded.toFloat() / job.tracks.size },
                modifier = Modifier.fillMaxWidth()
            )
            else -> {}
        }
        if (job.message.isNotBlank() && job.stage != JobStage.FAILED) {
            Text(job.message, style = MaterialTheme.typography.bodySmall, color = Palette.Warn, modifier = Modifier.padding(top = 4.dp))
        }
        val bad = job.tracks.sumOf { it.errorSectors }
        if (bad > 0) {
            Text(
                "$bad spot(s) on the disc couldn't be read perfectly. The disc may be scratched or dirty; those moments may click or skip.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Warn, modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (job.identDone && !job.needsAttention) {
            Hint(job.meta.source.label + if (job.coverNote.isNotBlank()) "  \u00B7  Cover: " + job.coverNote else "")
        }
        if (job.needsAttention) NameEditor(job) { meta -> RipRunner.confirm(context, job.id, meta) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
            if (job.stage.active) OutlinedButton(onClick = { RipRunner.cancel(context, job.id) }) { Text("Cancel") }
            if (job.stage == JobStage.FAILED && job.ripDone) OutlinedButton(onClick = { RipRunner.retry(context, job.id) }) { Text("Retry saving") }
            if (!job.stage.active) {
                val keeping = job.tracks.any { it.ripped && !it.uploaded } && job.stage != JobStage.CANCELLED
                if (keeping && !sure) TextButton(onClick = { sure = true }) { Text("Delete from the tablet") }
                else TextButton(onClick = { RipRunner.remove(context, job.id) }) { Text(if (keeping) "Yes, delete the ripped files" else "Remove from the list") }
            }
        }
    }
}

/** The names found for a disc, to check and fix before anything is saved on the network. */
@Composable
private fun NameEditor(job: RipJob, onConfirm: (app.camdeck.rip.AlbumMeta) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val n = job.tracks.size
    var artist by remember(job.id, job.meta) { mutableStateOf(job.meta.artist) }
    var album by remember(job.id, job.meta) { mutableStateOf(job.meta.album) }
    var year by remember(job.id, job.meta) { mutableStateOf(job.meta.year) }
    val titles = remember(job.id, job.meta) { mutableStateListOf<String>().apply { for (i in 0 until n) add(job.meta.tracks.getOrNull(i).orEmpty()) } }
    val preview = RipEdit.apply(job.meta, artist, album, year, titles.toList(), n)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Text("Check the names", style = MaterialTheme.typography.titleSmall)
        Text(job.meta.source.label, style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
        if (job.meta.note.isNotBlank()) Text(job.meta.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Text(
            "Cover: " + (if (job.hasCover) job.coverNote.ifBlank { "found" } else "none found"),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )
        OutlinedTextField(artist, { artist = it; AppState.touch() }, label = { Text("Artist") }, singleLine = true, textStyle = bidiStyle(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(album, { album = it; AppState.touch() }, label = { Text("Album") }, singleLine = true, textStyle = bidiStyle(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(year, { year = it.filter { c -> c.isDigit() }.take(4); AppState.touch() }, label = { Text("Year (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        for (i in 0 until n) {
            OutlinedTextField(
                titles[i], { titles[i] = it; AppState.touch() }, label = { Text("Track " + (i + 1)) },
                placeholder = { Text("Track " + String.format(java.util.Locale.US, "%02d", i + 1)) },
                singleLine = true, textStyle = bidiStyle(), modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            "Will be saved in: " + Bidi.ltrLine(Names.albumFolders(preview).joinToString("\\")),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )
        Button(enabled = RipEdit.canConfirm(artist, album), onClick = { onConfirm(preview) }) { Text("Save to the network") }
    }
}

@Composable
private fun PhotoCameraDialog(onFile: (File) -> Unit, onFail: (String) -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.trackTouches().fillMaxWidth(0.9f).widthIn(max = 760.dp).clip(RoundedCornerShape(24.dp)).background(cs.surface).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Photo of the CD or its case", style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
            Text("Fill the frame with the front of the case and avoid glare.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            RipCamera(Modifier.fillMaxWidth().heightIn(min = 300.dp, max = 440.dp), onCaptured = onFile, onFail = onFail)
            Row { Spacer(Modifier.weight(1f)); TextButton(onClick = onDismiss) { Text("Cancel") } }
        }
    }
}

/** The camera (CameraX), front camera first (the tablet's own is the one that faces you), with a button to switch. The picture is never mirrored. */
@Composable
private fun RipCamera(modifier: Modifier, onCaptured: (File) -> Unit, onFail: (String) -> Unit) {
    val context = LocalContext.current
    val owner = remember(context) { context.ripActivity() as? LifecycleOwner }
    var useFront by remember { mutableStateOf(true) }
    var hasFront by remember { mutableStateOf(true) }
    var hasBack by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }

    DisposableEffect(useFront, owner) {
        var provider: ProcessCameraProvider? = null
        ready = false
        if (owner == null) {
            onFail("The camera couldn't be started (no activity).")
            return@DisposableEffect onDispose { }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                hasFront = try { p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) } catch (_: Exception) { false }
                hasBack = try { p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) } catch (_: Exception) { false }
                val front = when {
                    useFront && hasFront -> true
                    !useFront && hasBack -> false
                    hasBack -> false
                    hasFront -> true
                    else -> {
                        onFail("This tablet has no camera CamDeck can use. Use Choose photo instead.")
                        return@addListener
                    }
                }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                p.unbindAll()
                p.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                previewView.scaleX = if (front) -1f else 1f
                ready = true
                EventLog.log("Rip", "Camera opened: " + if (front) "front" else "back")
            } catch (e: Exception) {
                EventLog.log("Rip", "Camera failed to open: " + e.javaClass.simpleName)
                onFail("The camera couldn't be started: " + (e.message ?: e.javaClass.simpleName))
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            try { provider?.unbindAll() } catch (_: Exception) {}
        }
    }

    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (!ready) CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        Row(
            Modifier.align(Alignment.BottomCenter).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            if (hasFront && hasBack) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Color(0x99000000)).clickable(enabled = !busy) { useFront = !useFront },
                    contentAlignment = Alignment.Center
                ) { Text("\uD83D\uDD04", fontSize = 24.sp) }
            }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(if (ready && !busy) Color.White else Color(0x88FFFFFF))
                    .border(4.dp, Color(0x55000000), CircleShape)
                    .clickable(enabled = ready && !busy) {
                        busy = true
                        AppState.touch()
                        val f = File(File(context.cacheDir, "capture").apply { mkdirs() }, "rip_case.jpg")
                        f.delete()
                        imageCapture.targetRotation = previewView.display?.rotation ?: DisplaySurface.ROTATION_0
                        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = false }
                        val opts = ImageCapture.OutputFileOptions.Builder(f).setMetadata(meta).build()
                        imageCapture.takePicture(opts, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                busy = false
                                onCaptured(f)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                busy = false
                                EventLog.log("Rip", "Photo failed: " + exception.imageCaptureError)
                                onFail("The photo couldn't be taken: " + (exception.message ?: "camera error"))
                            }
                        })
                    },
                contentAlignment = Alignment.Center
            ) { if (busy) CircularProgressIndicator(modifier = Modifier.size(30.dp)) }
            if (hasFront && hasBack) Spacer(Modifier.width(52.dp))
        }
    }
}
