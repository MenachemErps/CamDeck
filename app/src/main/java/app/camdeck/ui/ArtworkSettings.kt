package app.camdeck.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.camdeck.data.AppSettings
import app.camdeck.data.ArtworkOptions
import app.camdeck.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File

/** Overrides are app-private, bounded files. Built-ins remain available and are never modified. */
internal object ArtworkOverrides {
    var revision by mutableIntStateOf(0)
        private set
    private fun file(context: Context, entry: ArtworkEntry) = File(File(context.filesDir, "artwork"), entry.id + ".png")

    fun exists(context: Context, entry: ArtworkEntry) = file(context, entry).isFile

    fun read(context: Context, entry: ArtworkEntry): Bitmap? =
        runCatching { BitmapFactory.decodeFile(file(context, entry).absolutePath) }.getOrNull()

    fun save(context: Context, entry: ArtworkEntry, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(output.size() + n <= 8 * 1024 * 1024) { "Image is larger than 8 MB" }
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        } ?: error("Could not open image")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outMimeType in listOf("image/png", "image/webp")) { "Use a transparent PNG or WebP" }
        require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) { "Image must be at most 4096 pixels on each side" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 960) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: error("Could not decode image")
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            require(pixels.any { (it ushr 24) == 0 } && pixels.any { (it ushr 24) > 64 }) { "Artwork needs visible ink and real transparency" }
            val target = file(context, entry)
            target.parentFile?.mkdirs()
            val atomic = AtomicFile(target)
            val stream = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "Could not save image" }
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
        } finally { bitmap.recycle() }
    }

    fun reset(context: Context, entry: ArtworkEntry) { AtomicFile(file(context, entry)).delete() }
    fun changed() { revision++ }
}

@Composable
internal fun rememberArtworkPainter(entry: ArtworkEntry): Painter {
    val context = LocalContext.current.applicationContext
    val revision = ArtworkOverrides.revision
    // Key the whole state so a previous illustration cannot flash for a new subject.
    val override by key(entry.id, revision) {
        produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) { ArtworkOverrides.read(context, entry) }
        }
    }
    return override?.let { remember(it) { BitmapPainter(it.asImageBitmap()) } } ?: painterResource(entry.resource)
}

@Composable
internal fun ArtworkSettings(s: AppSettings) {
    val a = s.artwork
    fun update(transform: (ArtworkOptions) -> ArtworkOptions) = Prefs.update { it.copy(artwork = transform(it.artwork)) }
    SectionHeader("Illustrations", "Artwork uses spare space on the wide grid clock. Clock text and events always take priority.")
    SettingsCard {
        SwitchRow("Show illustrations", null, a.enabled) { v -> update { it.copy(enabled = v) } }
        SwitchRow("Adaptive clock layout", "Keep artwork beside the clock on event days when there is room. Compact event lists open to show every event. Turn off to restore the old layout.", a.adaptiveClock) { v -> update { it.copy(adaptiveClock = v) } }
        if (a.enabled) {
            SwitchRow("Weekly parsha", null, a.parsha) { v -> update { it.copy(parsha = v) } }
            SwitchRow("Occasion artwork", "Allow Jewish calendar dates and family events to replace the weekly parsha illustration. Off by default.", a.occasionArtwork) { v -> update { it.copy(occasionArtwork = v) } }
            if (a.occasionArtwork) {
                SwitchRow("Yomim Tovim and Chanukah", null, a.holidays) { v -> update { it.copy(holidays = v) } }
                SwitchRow("Special Jewish dates", null, a.special) { v -> update { it.copy(special = v) } }
                SwitchRow("Jewish seasons", "Can replace the weekly parsha for several weeks.", a.seasons) { v -> update { it.copy(seasons = v) } }
                SwitchRow("Erev Shabbos, Shabbos and Havdalah", null, a.shabbos) { v -> update { it.copy(shabbos = v) } }
                SwitchRow("Family occasions", "Matches event titles on the day itself. Artwork still depends on available clock space.", a.family) { v -> update { it.copy(family = v) } }
            }
            SliderRow("Size", a.size, 50..100, 5, { "$it%" }) { v -> update { it.copy(size = v) } }
            SliderRow("Opacity", a.opacity, 30..100, 5, { "$it%" }) { v -> update { it.copy(opacity = v) } }
        }
        var preview by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { preview = true }) { Text("Preview or replace artwork") }
        if (preview) ArtworkPreview { preview = false }
        TextButton(onClick = { update { ArtworkOptions() } }) { Text("Reset illustration settings") }
    }
}

@Composable
private fun ArtworkPreview(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val entries = ArtworkCatalog.entries
    var index by rememberSaveable { mutableIntStateOf(entries.indexOfFirst { it.id == "vayechi" }.coerceAtLeast(0)) }
    val entry = entries[index]
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val revision = ArtworkOverrides.revision
    val custom = remember(entry, revision) { ArtworkOverrides.exists(context, entry) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val target = entry
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ArtworkOverrides.save(context, target, uri) }
                    ArtworkOverrides.changed()
                    message = "Replacement saved"
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { message = e.message ?: "Could not import artwork" }
                finally { busy = false }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(entry.name) },
        text = {
            Column {
                Image(rememberArtworkPainter(entry), entry.name,
                    Modifier.fillMaxWidth().aspectRatio(2.4f).background(Color(0xFF254269)).padding(4.dp),
                    contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(Color.White))
                Slider(value = index.toFloat(), onValueChange = { index = it.toInt().coerceIn(entries.indices); message = "" },
                    valueRange = 0f..entries.lastIndex.toFloat(), enabled = !busy)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !busy && index > 0, onClick = { index--; message = "" }) { Text("Previous") }
                    TextButton(enabled = !busy && index < entries.lastIndex, onClick = { index++; message = "" }) { Text("Next") }
                }
                Text("${index + 1} of ${entries.size} · ${if (custom) "Custom" else "Built-in"}")
                OutlinedButton(enabled = !busy, onClick = { launcher.launch("image/*") }) { Text("Import PNG or WebP") }
                if (custom) TextButton(enabled = !busy, onClick = {
                    ArtworkOverrides.reset(context, entry); ArtworkOverrides.changed(); message = "Built-in restored"
                }) { Text("Restore built-in") }
                if (message.isNotBlank()) Text(message)
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Done") } }
    )
}
