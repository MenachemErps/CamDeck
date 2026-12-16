@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Surface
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.camdeck.AppState
import app.camdeck.data.AiKeys
import app.camdeck.data.AiUsage
import app.camdeck.data.AppSettings
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Prefs
import app.camdeck.data.VisionProvider
import app.camdeck.info.InviteOcr
import app.camdeck.info.InviteScanner
import app.camdeck.kiosk.KioskHelper
import app.camdeck.util.EventLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import kotlin.math.max

// Material 3 pass (Dec 16): the camera's shutter and switch-camera buttons have names and button roles for TalkBack (they had none; the switch
// button was an emoji); the Aa toggle has a 48 dp touch area; the photo thumbnail and viewer say what a tap does; changing the AI service (which
// clears the saved key) and removing the key ask first; the text uses the theme's type roles; the camera and photo buttons have no emoji.

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Decodes a stored invitation photo, shrunk to about [maxSide] pixels, off the main thread. */
@Composable
private fun rememberImage(path: String, maxSide: Int): ImageBitmap? {
    val img by produceState<ImageBitmap?>(null, path, maxSide) {
        value = withContext(Dispatchers.IO) {
            try {
                if (!File(path).exists()) return@withContext null
                val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, b)
                var sample = 1
                while (max(b.outWidth, b.outHeight) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    return img
}

/** Thumbnail of a scanned invitation. */
@Composable
fun InviteImage(path: String, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    val img = rememberImage(path, 700)
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(Palette.Card).border(1.dp, Palette.Stroke, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "View the invitation photo larger", role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (img != null) {
            Image(img, contentDescription = "Invitation photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
        } else {
            Text("Photo not found", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        }
    }
}

/** Full-screen view of an invitation photo. Tap anywhere to close. */
@Composable
fun InviteImageViewer(path: String, onDismiss: () -> Unit) {
    val img = rememberImage(path, 2048)
    ReturnWhenIdle(Prefs.current.homeReturnSec) { onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.trackTouches().fillMaxSize().background(Color(0xF0000000)).clickable(onClickLabel = "Close the photo", role = Role.Button) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            if (img != null) Image(img, contentDescription = "Invitation photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(12.dp))
            else CircularProgressIndicator(color = Palette.Accent)
        }
    }
}

// ------------------------------------------------------------------ in-app camera

/**
 * Camera inside CamDeck (CameraX), front camera first, with a button to switch to the back one.
 * Staying inside the app means kiosk pinning, auto-return and the idle timers are never disturbed.
 *
 * The front camera's preview is shown un-mirrored so the invitation's text reads normally while
 * framing, and the saved photo is never mirrored (CameraX mirrors front-camera photos by default,
 * which would turn Hebrew and English text backwards for the scanner).
 */
@Composable
private fun InAppCamera(modifier: Modifier, onCaptured: (File) -> Unit, onFail: (String) -> Unit) {
    val context = LocalContext.current
    val owner = remember(context) { context.findActivity() as? LifecycleOwner }
    var useFront by remember { mutableStateOf(true) }
    var hasFront by remember { mutableStateOf(true) }
    var hasBack by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val previewView = remember {
        PreviewView(context).apply {
            // TextureView-based: draws correctly inside a dialog window.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
    }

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
                    hasBack -> false
                    hasFront -> true
                    else -> {
                        EventLog.log("Invite", "Camera: this tablet reports no camera")
                        onFail("This tablet has no camera CamDeck can use. Use \u201CChoose photo\u201D instead.")
                        return@addListener
                    }
                }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                p.unbindAll()
                p.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                previewView.scaleX = if (front) -1f else 1f
                ready = true
                EventLog.log("Invite", "Camera opened: ${if (front) "front" else "back"}")
            } catch (e: Exception) {
                EventLog.log("Invite", "Camera failed to open: ${e.javaClass.simpleName}: ${e.message}")
                onFail("The camera couldn't be started: ${e.message ?: e.javaClass.simpleName}")
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            try { provider?.unbindAll() } catch (_: Exception) {}
        }
    }

    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (!ready) CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.align(Alignment.Center))
        Row(
            Modifier.align(Alignment.BottomCenter).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            if (hasFront && hasBack) {
                // Switch camera: a Material icon with a name and a button role (it was an emoji with neither).
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Color(0x99000000))
                        .clickable(enabled = !busy, onClickLabel = if (useFront) "Switch to the back camera" else "Switch to the front camera", role = Role.Button) {
                            useFront = !useFront
                        },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Refresh, contentDescription = "Switch camera", tint = Color.White, modifier = Modifier.size(26.dp)) }
            }
            // Shutter
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(if (ready && !busy) Color.White else Color(0x88FFFFFF))
                    .border(4.dp, Color(0x55000000), CircleShape)
                    .clickable(enabled = ready && !busy, onClickLabel = "Take the photo", role = Role.Button) {
                        busy = true
                        AppState.touch()
                        val f = File(File(context.cacheDir, "capture").apply { mkdirs() }, "invite.jpg")
                        f.delete()
                        imageCapture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                        val meta = ImageCapture.Metadata().apply { isReversedHorizontal = false }
                        val opts = ImageCapture.OutputFileOptions.Builder(f).setMetadata(meta).build()
                        imageCapture.takePicture(opts, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                EventLog.log("Invite", "Photo taken: ${f.length() / 1024} KB")
                                busy = false
                                onCaptured(f)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                busy = false
                                EventLog.log("Invite", "Photo failed: ${exception.imageCaptureError} ${exception.message}")
                                onFail("The photo couldn't be taken: ${exception.message ?: "camera error"}")
                            }
                        })
                    }
                    .semantics { contentDescription = "Take photo" },
                contentAlignment = Alignment.Center
            ) { if (busy) CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(30.dp)) }
            if (hasFront && hasBack) Spacer(Modifier.width(52.dp))
        }
    }
}

/**
 * The small "Aa" button (shown only when Settings \u2192 Invitation scanner \u2192 English test reader is on). Lit = the next photo
 * is read on the tablet by ML Kit (English only, no API key, no scan limit); dark = the usual AI scanner. It has a 48 dp touch area.
 */
@Composable
private fun AaToggle(on: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (on) Palette.Accent else Color(0x99000000))
            .border(1.dp, if (on) Palette.Accent else Color(0x66FFFFFF), shape)
            .clickable(role = Role.Button) { AppState.touch(); onToggle() }
            .semantics { contentDescription = if (on) "English test reader on. Tap for the AI scanner." else "Use the English test reader" }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("Aa", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (on) Text("English \u00B7 on tablet", color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

// ------------------------------------------------------------------ scan flow

private sealed class ScanStage {
    data object Pick : ScanStage()
    data object Camera : ScanStage()
    data class Working(val message: String, val onTablet: Boolean = false) : ScanStage()
    data class Failed(val message: String, val onTablet: Boolean = false) : ScanStage()
    data class Review(val result: InviteScanner.ScanResult) : ScanStage()
}

/** The steps of the last scan, as written to the Diagnostics log. */
@Composable
private fun ScanLogBox() {
    val lines by InviteScanner.lastLog.collectAsState()
    if (lines.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Card)
            .verticalScroll(rememberScrollState()).padding(8.dp)
    ) {
        Text("What happened (also in Settings \u2192 Diagnostics):", color = Palette.TextDim, style = MaterialTheme.typography.labelSmall)
        lines.forEach { Text(it, color = Palette.Text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp) }
    }
}

/**
 * Snap or pick an invitation, read it, then open the filled-in event editor so the user can check
 * and fix everything before saving. Nothing is saved until "Save" in the editor.
 * [startWithCamera] opens straight into the in-app camera (the calendar card's camera icon).
 */
@Composable
fun InviteScanDialog(day: LocalDate?, startWithCamera: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val settings = Prefs.current
    // Main key or any backup. Before, a scan was only possible with a main key.
    val hasKey = AiKeys.hasAny(settings)
    // Checked when the dialog opens; the scan checks again before anything is sent.
    val limitMsg = remember { AiUsage.blockedReason() }
    val aiReady = hasKey && limitMsg == null
    // TEST: the Aa button. Only offered when switched on in Settings; starts lit only when the AI can't be used right now.
    val testOffered = ExtraPrefs.current.inviteMlKitTest
    var onTablet by remember { mutableStateOf(testOffered && !aiReady) }
    val canScan = aiReady || (testOffered && onTablet)
    var stage by remember { mutableStateOf<ScanStage>(if (startWithCamera && canScan) ScanStage.Camera else ScanStage.Pick) }

    fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppState.touch()
        if (granted) {
            stage = ScanStage.Camera
        } else {
            EventLog.log("Invite", "Camera permission denied")
            stage = ScanStage.Failed("Camera access was not allowed. Allow it in Android Settings \u2192 Apps \u2192 CamDeck \u2192 Permissions, or use \u201CChoose photo\u201D.")
        }
    }

    // The calendar icon opens straight into the camera: ask for permission first if needed.
    LaunchedEffect(Unit) {
        if (stage is ScanStage.Camera && !hasCameraPermission()) {
            stage = ScanStage.Pick
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    fun openCamera() {
        if (hasCameraPermission()) stage = ScanStage.Camera else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    /**
     * Leaving CamDeck for the system photo picker: pause auto-return and the idle timers (they
     * would close this screen and lose the photo), and unpin if CamDeck is pinned in kiosk mode,
     * since a pinned app can't open another app. Coming back re-pins (MainActivity.onResume).
     */
    fun leaveApp() {
        AppState.suppressAutoReturn(10 * 60_000L)
        val a = activity
        if (a != null && KioskHelper.isInLockTask(a)) {
            try { a.stopLockTask() } catch (_: Exception) {}
        }
    }

    fun backInApp() {
        AppState.suppressUntil = 0L
        AppState.touch()
    }

    fun process(uri: Uri, temp: File?) {
        // Read the choice once, so flipping Aa while it works can't mix the two readers.
        val local = testOffered && onTablet
        stage = ScanStage.Working(if (local) "Reading the English text on the tablet\u2026" else "Reading the invitation\u2026", local)
        scope.launch {
            stage = try {
                ScanStage.Review(
                    if (local) InviteOcr.scan(context, uri, Prefs.current, day)
                    else InviteScanner.scan(context, uri, Prefs.current, day)
                )
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                ScanStage.Failed(e.message ?: "The scan failed.", local)
            } finally {
                if (temp != null) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temp.delete() }
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        backInApp()
        if (uri != null) process(uri, null) else EventLog.log("Invite", "Photo picker closed without a photo")
    }

    val st = stage
    if (st is ScanStage.Review) {
        val draft = st.result.draft
        EventEditorDialog(
            initial = null,
            day = draft.date,
            draft = draft,
            review = st.result.review,
            onDismiss = {
                // Discarded (not saved): remove the stored photo too.
                if (Prefs.current.customEvents.none { it.id == draft.id } && draft.imagePath.isNotBlank()) {
                    try { File(draft.imagePath).delete() } catch (_: Exception) {}
                }
                onDismiss()
            }
        )
        return
    }

    ReturnWhenIdle(settings.homeReturnSec, minSeconds = 120) { if (stage !is ScanStage.Working) onDismiss() }
    Dialog(onDismissRequest = { if (stage !is ScanStage.Working) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .trackTouches()
                .width(if (st is ScanStage.Camera) 760.dp else 520.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Palette.Surface)
                .border(1.dp, Palette.Stroke, RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Scan an invitation", color = Palette.Text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            when (st) {
                is ScanStage.Camera -> {
                    Text(
                        if (testOffered && onTablet) "English test reader: English cards only, read on the tablet. Tap Aa for the AI scanner."
                        else "Hold the card flat and fill the frame. Avoid glare.",
                        color = if (testOffered && onTablet) Palette.Accent else Palette.TextDim, style = MaterialTheme.typography.bodyMedium
                    )
                    Box(Modifier.fillMaxWidth().heightIn(min = 300.dp, max = 440.dp)) {
                        InAppCamera(
                            Modifier.fillMaxSize(),
                            onCaptured = { f -> process(Uri.fromFile(f), f) },
                            onFail = { msg -> stage = ScanStage.Failed(msg) }
                        )
                        if (testOffered) {
                            AaToggle(onTablet, { onTablet = !onTablet }, Modifier.align(Alignment.TopEnd).padding(10.dp))
                        }
                    }
                    Row {
                        TextButton(onClick = {
                            leaveApp()
                            try {
                                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            } catch (_: ActivityNotFoundException) {
                                backInApp()
                                stage = ScanStage.Failed("No photo picker found on this tablet.")
                            }
                        }) { Text("Choose a photo instead") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                    }
                }
                is ScanStage.Working -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(32.dp))
                        Column {
                            Text(st.message, color = Palette.Text, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (st.onTablet) "Usually a few seconds. Nothing is sent anywhere." else "Usually 5\u201320 seconds; some models take longer.",
                                color = Palette.TextDim, style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    // The step list belongs to the AI scanner; the test reader writes to Settings \u2192 Diagnostics only.
                    if (!st.onTablet) ScanLogBox()
                }
                is ScanStage.Failed -> {
                    Text(st.message, color = Palette.Bad, style = MaterialTheme.typography.bodyMedium)
                    if (st.onTablet) Text("Details are in Settings \u2192 Diagnostics.", color = Palette.TextDim, style = MaterialTheme.typography.bodySmall)
                    else ScanLogBox()
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { stage = ScanStage.Pick }) { Text("Try again") }
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }
                else -> {
                    when {
                        testOffered && onTablet -> Text(
                            "English test reader (Aa): English cards only, read on the tablet with no API key. You'll check everything before it's saved.",
                            color = Palette.Accent, style = MaterialTheme.typography.bodyMedium
                        )
                        !hasKey -> Text(
                            "Add an API key first: Settings \u2192 AI & API keys." + if (testOffered) " Or tap Aa to try the English test reader." else "",
                            color = Palette.Warn, style = MaterialTheme.typography.bodyMedium
                        )
                        limitMsg != null -> Text(
                            limitMsg + if (testOffered) " Tap Aa to try the English test reader." else "",
                            color = Palette.Warn, style = MaterialTheme.typography.bodyMedium
                        )
                        else -> Text(
                            "Hebrew, English or both. You'll check everything before it's saved.",
                            color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = canScan, onClick = { openCamera() }) { Text("Take photo") }
                        OutlinedButton(enabled = canScan, onClick = {
                            leaveApp()
                            try {
                                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            } catch (_: ActivityNotFoundException) {
                                backInApp()
                                stage = ScanStage.Failed("No photo picker found on this tablet.")
                            }
                        }) { Text("Choose photo") }
                        if (testOffered) AaToggle(onTablet, { onTablet = !onTablet })
                    }
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ settings

/**
 * Settings -> AI & API keys: the main AI service, its model and its key.
 * Dec 16: changing the service clears the saved key and model (each service has its own), and Remove deletes the key; both ask first. A key that was
 * saved in a key backup (Settings \u2192 Backup \u2192 API key backup) can be restored from it.
 */
@Composable
fun InviteScannerSettings(s: AppSettings) {
    val scope = rememberCoroutineScope()
    var keyDraft by remember { mutableStateOf("") }
    var modelDraft by remember(s.visionModel, s.visionProvider) { mutableStateOf(s.visionModel) }
    var loading by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var pendingService by remember { mutableStateOf<VisionProvider?>(null) }
    var confirmRemoveKey by remember { mutableStateOf(false) }
    var models by remember(s.visionProvider, s.visionKey) { mutableStateOf<List<InviteScanner.ModelInfo>?>(null) }
    var loadError by remember(s.visionProvider, s.visionKey) { mutableStateOf<String?>(null) }
    val inUse = s.visionModel.ifBlank { s.visionProvider.defaultModel }
    val canList = s.visionKey.isNotBlank() || s.visionProvider == VisionProvider.OPENROUTER

    fun load() {
        loading = true
        loadError = null
        scope.launch {
            try {
                models = InviteScanner.listModels(Prefs.current)
            } catch (e: Exception) {
                loadError = e.message
                models = null
            }
            loading = false
        }
    }
    // Load the list by itself (OpenRouter's list is public, so it loads even before a key is set).
    LaunchedEffect(s.visionProvider, s.visionKey) { if (canList) load() }

    SectionHeader("Main AI service", "Used first for invitation scans, the fact of the day and the Friday vort. If it fails, the backup keys below are tried in order.")
    SettingsCard {
        ChoiceRow("Service", VisionProvider.entries.map { it to it.label }, s.visionProvider) { v ->
            if (v != s.visionProvider) {
                // With no saved key there is nothing to lose; with one, ask first.
                if (s.visionKey.isBlank()) Prefs.update { it.copy(visionProvider = v, visionModel = "", visionKey = "") } else pendingService = v
            }
        }
        Hint(
            if (s.visionProvider == VisionProvider.OPENROUTER)
                "OpenRouter: one key for hundreds of models, including free ones. Free models cost nothing but are shared, so they're sometimes busy or slower; a paid model is more reliable. Get a key at openrouter.ai \u2192 Keys."
            else "Changing the service clears the saved key, since each service has its own."
        )
        Text(
            if (s.visionKey.isBlank()) "API key: not set" else "API key: saved",
            color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                keyDraft, { keyDraft = it.trim(); AppState.touch() },
                label = { Text("API key") }, singleLine = true, modifier = Modifier.weight(1f),
                visualTransformation = PasswordVisualTransformation()
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(visionKey = keyDraft) }; keyDraft = "" }, enabled = keyDraft.isNotBlank()) { Text("Save") }
            if (s.visionKey.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { confirmRemoveKey = true }) { Text("Remove") }
            }
        }
        ThinDivider()

        // ---- model dropdown
        Text("Model", color = Palette.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        val list = models
        val current = list?.firstOrNull { it.id == inUse }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { if (!list.isNullOrEmpty()) menuOpen = true else if (canList) load() }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(current?.name ?: inUse, color = Palette.Text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            when {
                                loading -> "Loading the list\u2026"
                                current != null -> (if (current.recommended) "\u2605 Recommended \u00B7 " else "") + current.detail.ifBlank { current.id }
                                list != null -> "Not in this list \u00B7 $inUse"
                                else -> "Tap to load the list"
                            },
                            color = if (current?.free == true) Palette.Good else Palette.TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1
                        )
                    }
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Palette.TextDim)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, modifier = Modifier.heightIn(max = 460.dp)) {
                    var shownPaidHeader = false
                    list?.forEachIndexed { i, m ->
                        if (i == 0 && m.free) Text("  FREE", color = Palette.Good, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                        if (!m.free && !shownPaidHeader && list.any { it.free }) {
                            shownPaidHeader = true
                            Text("  PAID", color = Palette.TextDim, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
                        }
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        (if (m.recommended) "\u2605 " else "") + m.name + if (m.id == inUse) "  \u2713" else "",
                                        color = if (m.recommended) Palette.Accent else Palette.Text, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (m.recommended || m.id == inUse) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    Text(
                                        (if (m.recommended) "Recommended \u00B7 " else "") + listOf(m.detail, if (m.name != m.id) m.id else "").filter { it.isNotBlank() }.joinToString(" \u00B7 "),
                                        color = if (m.free) Palette.Good else Palette.TextDim, style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            },
                            onClick = {
                                menuOpen = false
                                Prefs.update { it.copy(visionModel = m.id) }
                            }
                        )
                    }
                }
            }
            OutlinedButton(enabled = canList && !loading, onClick = { load() }) { Text(if (loading) "\u2026" else "Refresh") }
        }
        list?.firstOrNull { it.recommended }?.let { rec ->
            if (rec.id != inUse) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recommended: ${rec.name}", color = Palette.Accent, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { Prefs.update { it.copy(visionModel = rec.id) } }) { Text("Use it") }
                }
            }
        }
        if (list != null) Hint("${list.size} model(s) that can read photos" + (list.count { it.free }.let { if (it > 0) ", $it free (listed first)" else "" }) + ". \u2605 = recommended, picked by a simple rule; free models change often.")
        loadError?.let { Text(it, color = Palette.Bad, style = MaterialTheme.typography.bodyMedium) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                modelDraft, { modelDraft = it.trim(); AppState.touch() },
                label = { Text("Or type a model name") }, singleLine = true, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = { Prefs.update { it.copy(visionModel = modelDraft) } }, enabled = modelDraft != s.visionModel) { Text("Save") }
        }
        Hint("The key is never shown again, never written to the log, and left out of backups and settings exports.")
    }
    pendingService?.let { v ->
        AlertDialog(
            onDismissRequest = { pendingService = null },
            title = { Text("Change to ${v.label}?") },
            text = {
                Text(
                    "Each service has its own key, so the saved ${s.visionProvider.label} key and the chosen model are cleared. " +
                        "Keep the key somewhere safe, or save a key backup in Settings \u2192 Backup first, if you may want to switch back."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingService = null
                    Prefs.update { it.copy(visionProvider = v, visionModel = "", visionKey = "") }
                }) { Text("Change") }
            },
            dismissButton = { TextButton(onClick = { pendingService = null }) { Text("Cancel") } },
        )
    }
    if (confirmRemoveKey) {
        AlertDialog(
            onDismissRequest = { confirmRemoveKey = false },
            title = { Text("Remove the API key?") },
            text = {
                Text(
                    "The saved key is deleted from this tablet. Invitation scans, the fact of the day and the vort stop using this service until a key " +
                        "is entered again (the backup keys are tried first, if there are any). A key backup file (Settings \u2192 Backup) can put it back."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveKey = false
                    Prefs.update { it.copy(visionKey = "") }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveKey = false }) { Text("Cancel") } },
        )
    }
}

/** Settings -> Calendar & events: invitation scanner options and a button to scan one. */
@Composable
fun InviteScannerOptions(s: AppSettings) {
    var scanning by remember { mutableStateOf(false) }
    val x = ExtraPrefs.current
    SectionHeader(
        "Invitation scanner",
        "Photograph a wedding, bar mitzvah or any invitation; CamDeck fills in the event and you check it before saving. The AI service, backup keys and scan limits are in Settings \u2192 AI & API keys."
    )
    SettingsCard {
        SwitchRow(
            "Titles: family names only",
            "\u05D7\u05EA\u05D5\u05E0\u05D4: \u05DB\u05D4\u05DF - \u05DC\u05D5\u05D9 / Wedding: Cohen - Levi (groom's family first). Full names go in the notes. Off: the title as the scanner wrote it.",
            s.inviteLastFirst
        ) { v -> Prefs.update { it.copy(inviteLastFirst = v) } }
        SwitchRow("Camera icon on the month calendar", "One tap opens the camera to scan an invitation.", s.calScanIcon) { v ->
            Prefs.update { it.copy(calScanIcon = v) }
        }
        SwitchRow(
            "Test: English reader on the tablet (Aa)",
            "Adds a small Aa button to the scan camera. Tap it to read an English card on the tablet with Google ML Kit instead of the AI: " +
                "no API key, no scan limit, nothing sent. It can't read Hebrew and picks the fields out with simple rules, so check everything. " +
                "Off: the reader never starts.",
            x.inviteMlKitTest
        ) { v -> ExtraPrefs.update { it.copy(inviteMlKitTest = v) } }
        Hint(
            "Privacy: the photo goes only to the AI service that reads it (the main one, or a backup if the main one fails), once per scan. " +
                "With Aa lit, the photo isn't sent anywhere. " +
                "The photo and the event stay in CamDeck's private storage on this tablet (plus the tablet-calendar backup of the event text). " +
                "Every scan step is written to Settings \u2192 Diagnostics."
        )
        Button(onClick = { scanning = true }, enabled = AiKeys.hasAny(s) || x.inviteMlKitTest, modifier = Modifier.padding(top = 4.dp)) {
            Text("Scan an invitation")
        }
    }
    if (scanning) InviteScanDialog(null) { scanning = false }
}
