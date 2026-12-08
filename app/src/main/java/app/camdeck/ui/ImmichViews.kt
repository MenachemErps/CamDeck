@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.camdeck.ui

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.camdeck.AppState
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Placement
import app.camdeck.data.Prefs
import app.camdeck.info.ImmichMemories
import app.camdeck.util.NetworkMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ------------------------------------------------------------------ captions

private fun yearsText(p: ImmichMemories.Photo): String = when (val y = p.yearsAgo) {
    0 -> "Earlier this year"
    1 -> "1 year ago"
    else -> "$y years ago"
}

private fun takenText(p: ImmichMemories.Photo): String {
    val d = try { LocalDate.parse(p.takenAt.take(10)) } catch (_: Exception) { null } ?: return ""
    return d.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))
}

/** "3 years ago", with the day in front for a memory from earlier this week ("Thu · 3 years ago"). */
private fun headline(p: ImmichMemories.Photo): String {
    val today = LocalDate.now()
    val day = when (p.forDate) {
        today -> ""
        today.minusDays(1) -> "Yesterday \u00B7 "
        else -> p.forDate.format(DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)) + " \u00B7 "
    }
    return day + yearsText(p)
}

@Composable
private fun rememberPhoto(id: String, bigPx: Int): Bitmap? {
    val context = LocalContext.current
    val b by produceState<Bitmap?>(null, id, bigPx) {
        // The small thumbnail first (usually saved already), then the sharp picture.
        value = ImmichMemories.image(context, id, false, 360)
        ImmichMemories.image(context, id, true, bigPx)?.let { value = it }
    }
    return b
}

// ------------------------------------------------------------------ the card

/**
 * The photo card: Immich's memories for today (or the last week) as a slow slideshow, the way
 * the Google Photos memories widget shows them. Tap it for the big viewer. Nothing outside the
 * memory list can be opened from here.
 */
@Composable
fun ImmichCard(modifier: Modifier) {
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val st by ImmichMemories.state.collectAsState()
    val keyTick by ImmichMemories.keyTick.collectAsState()
    val online by NetworkMonitor.online.collectAsState()
    val configured = remember(keyTick, x.immichUrl) { ImmichMemories.configured() }
    // The list is downloaded at most once a day / every 6 hours; this loop only checks whether it's due.
    LaunchedEffect(x.immichUrl, x.immichRange, keyTick, online) {
        while (true) {
            ImmichMemories.refresh(context)
            delay(30 * 60_000L)
        }
    }
    val photos = st.photos
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(photos, x.immichSlideSec) {
        index = 0
        if (photos.isEmpty()) return@LaunchedEffect
        ImmichMemories.warm(context, photos.take(2).map { it.id })
        while (photos.size > 1) {
            delay(x.immichSlideSec.coerceIn(4, 60) * 1000L)
            index = (index + 1) % photos.size
            ImmichMemories.warm(context, listOf(photos[(index + 1) % photos.size].id))
        }
    }
    var openId by remember { mutableStateOf<String?>(null) }
    openId?.let { id -> ImmichViewer(id) { openId = null } }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.clip(shape).background(Palette.Card).border(1.dp, Palette.Stroke, shape)
            .clickable(enabled = photos.isNotEmpty()) { openId = photos.getOrNull(index)?.id }
    ) {
        when {
            !configured -> CardNote("\uD83D\uDDBC\uFE0F Photos from Immich", "Finish setting it up in Settings \u2192 Photos.")
            photos.isEmpty() -> CardNote(
                if (st.loading) "Loading memories\u2026" else "No memories " + if (x.immichRange == 1) "this week" else "today",
                st.status.ifBlank { "Immich has nothing featured for " + (if (x.immichRange == 1) "the last 7 days" else "today") + ". New ones come every day." }
            )
            else -> {
                val p = photos[index.coerceIn(0, photos.size - 1)]
                Crossfade(targetState = p, modifier = Modifier.fillMaxSize(), animationSpec = tween(1200), label = "memory") { ph ->
                    KenBurns(ph, x.immichSlideSec)
                }
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column {
                        Text(headline(p), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOf(takenText(p), p.place).filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                        if (sub.isNotBlank()) Text(sub, color = Color(0xDDFFFFFF), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (photos.size > 1) {
                    Text(
                        "${index + 1} / ${photos.size}", color = Color.White, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                            .background(Color(0x88000000), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CardNote(title: String, text: String) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
        Text(title, color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** A photo that slowly zooms in while it is shown. */
@Composable
private fun KenBurns(p: ImmichMemories.Photo, seconds: Int) {
    val bmp = rememberPhoto(p.id, 1280)
    val zoom = remember(p.id) { Animatable(1f) }
    LaunchedEffect(p.id) { zoom.animateTo(1.12f, tween(seconds.coerceIn(4, 60) * 1000 + 1500, easing = LinearEasing)) }
    Box(Modifier.fillMaxSize()) {
        bmp?.let {
            Image(
                it.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value },
                contentScale = ContentScale.Crop
            )
        }
        if (p.isVideo) VideoBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
    }
}

@Composable
private fun VideoBadge(modifier: Modifier) {
    Text(
        "\u25B6 Video", color = Color.White, fontSize = 11.sp,
        modifier = modifier.background(Color(0x88000000), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

// ------------------------------------------------------------------ the big viewer

/**
 * Full-screen viewer for the memory list only: swipe between photos, pinch or double-tap to zoom,
 * a strip of thumbnails grouped by year, and a slideshow button. Goes back to the cameras by
 * itself when nobody touches it.
 */
@Composable
fun ImmichViewer(startId: String, onDismiss: () -> Unit) {
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 180) { onDismiss() }
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val st by ImmichMemories.state.collectAsState()
    val photos = st.photos
    LaunchedEffect(photos.isEmpty()) { if (photos.isEmpty()) onDismiss() }
    if (photos.isEmpty()) return
    val start = remember { photos.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { photos.size }
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val strip = rememberLazyListState()
    LaunchedEffect(pager.currentPage, photos) {
        zoomed = false
        ImmichMemories.warm(context, (1..2).mapNotNull { photos.getOrNull((pager.currentPage + it) % photos.size)?.id })
        strip.animateScrollToItem((pager.currentPage - 3).coerceAtLeast(0))
    }
    LaunchedEffect(playing, pager.currentPage, photos.size) {
        if (!playing || photos.size < 2) return@LaunchedEffect
        delay(x.immichSlideSec.coerceIn(4, 60) * 1000L)
        pager.animateScrollToPage((pager.currentPage + 1) % photos.size)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.trackTouches().fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = !zoomed,
                key = { photos.getOrNull(it)?.id ?: it },
                modifier = Modifier.fillMaxSize()
            ) { page ->
                photos.getOrNull(page)?.let { p ->
                    ZoomablePhoto(p, onTap = { chrome = !chrome }, onZoom = { z -> if (page == pager.currentPage) zoomed = z })
                }
            }
            val cur = photos.getOrNull(pager.currentPage.coerceIn(0, photos.size - 1))
            if (chrome && cur != null) {
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(headline(cur), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = listOf(takenText(cur), cur.place, if (cur.isVideo) "Video (picture only)" else "").filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                        Text(sub, color = Color(0xDDFFFFFF), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilterChip(
                        selected = x.immichRange == 0,
                        onClick = { ExtraPrefs.update { it.copy(immichRange = 0) }; scope.launch { ImmichMemories.refresh(context) } },
                        label = { Text("Today") }
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = x.immichRange == 1,
                        onClick = { ExtraPrefs.update { it.copy(immichRange = 1) }; scope.launch { ImmichMemories.refresh(context) } },
                        label = { Text("This week") }
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = playing, onClick = { playing = !playing; AppState.touch() },
                        label = { Text(if (playing) "\u23F8 Slideshow" else "\u25B6 Slideshow") }
                    )
                    Text(
                        "${pager.currentPage + 1} / ${photos.size}", color = Color.White, fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White) }
                }
                LazyRow(
                    state = strip,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(photos, key = { _, p -> p.id }) { i, p ->
                        val firstOfGroup = i == 0 || photos[i - 1].year != p.year || photos[i - 1].forDate != p.forDate
                        StripThumb(p, i == pager.currentPage, if (firstOfGroup) p.year.toString() else null) {
                            scope.launch { pager.animateScrollToPage(i) }
                            AppState.touch()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StripThumb(p: ImmichMemories.Photo, current: Boolean, label: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, p.id) { value = ImmichMemories.image(context, p.id, false, 200) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.size(72.dp).clip(shape)
            .border(if (current) 3.dp else 0.dp, if (current) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .background(Color(0xFF222222)).clickable { onClick() }
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (label != null) {
            Text(
                label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).background(Color(0x99000000), RoundedCornerShape(bottomEnd = 8.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
    }
}

/** One photo in the viewer. Pinch or double-tap to zoom; while zoomed, drag to look around. */
@Composable
private fun ZoomablePhoto(p: ImmichMemories.Photo, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val bmp = rememberPhoto(p.id, 2048)
    var scale by remember(p.id) { mutableFloatStateOf(1f) }
    var offset by remember(p.id) { mutableStateOf(Offset.Zero) }
    val isZoomed = scale > 1.01f
    LaunchedEffect(isZoomed) { onZoom(isZoomed) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(p.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { pos ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val s = 2.5f
                            val maxX = size.width * (s - 1f) / 2f
                            val maxY = size.height * (s - 1f) / 2f
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val o = (c - pos) * (s - 1f)
                            scale = s
                            offset = Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
                        }
                        AppState.touch()
                    }
                )
            }
            .pointerInput(p.id) {
                // Two fingers zoom; one finger only pans while zoomed in (otherwise it swipes photos).
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers > 1 || scale > 1.01f) {
                            val ns = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val pan = event.calculatePan()
                            val maxX = size.width * (ns - 1f) / 2f
                            val maxY = size.height * (ns - 1f) / 2f
                            scale = ns
                            offset = if (ns <= 1.01f) Offset.Zero
                            else Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b == null) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        } else {
            Image(
                b.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
                contentScale = ContentScale.Fit
            )
        }
    }
}

// ------------------------------------------------------------------ settings

/** Settings → Photos. */
@Composable
fun ImmichSettings() {
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val scope = rememberCoroutineScope()
    val st by ImmichMemories.state.collectAsState()
    val keyTick by ImmichMemories.keyTick.collectAsState()
    val hasKey = remember(keyTick) { ImmichMemories.hasKey() }
    var url by remember { mutableStateOf(x.immichUrl) }
    var key by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    SectionHeader(
        "Photos from Immich",
        "A card with the photos your Immich server features as memories (\u201COn this day\u201D), for today or the last 7 days. " +
            "Only those photos can be opened; the rest of your library can't be seen from CamDeck."
    )
    SettingsCard {
        OutlinedTextField(
            url, { url = it; AppState.touch() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Immich server address") }, placeholder = { Text("192.168.1.5:2283") }
        )
        OutlinedTextField(
            key, { key = it; AppState.touch() }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            label = { Text(if (hasKey) "API key (saved; leave empty to keep it)" else "API key") },
            visualTransformation = PasswordVisualTransformation()
        )
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                busy = true
                result = "Checking\u2026"
                scope.launch {
                    result = ImmichMemories.test(url, key)
                    busy = false
                }
            }, enabled = !busy && url.isNotBlank()) { Text("Test") }
            Button(onClick = {
                ExtraPrefs.update { it.copy(immichUrl = ImmichMemories.cleanUrl(url)) }
                if (key.isNotBlank()) ImmichMemories.saveKey(key)
                key = ""
                if (ExtraPrefs.current.immichPlacement == Placement.OFF) ExtraPrefs.update { it.copy(immichPlacement = Placement.SIDE) }
                result = "Saved. The photo card is on; choose where it goes below."
                scope.launch { ImmichMemories.refresh(context, force = true) }
            }, enabled = url.isNotBlank() && (hasKey || key.isNotBlank())) { Text("Save") }
            if (hasKey) {
                TextButton(onClick = {
                    ImmichMemories.forget()
                    ImmichMemories.clearPictures(context)
                    result = "Key removed and saved photos deleted."
                }) { Text("Remove key") }
            }
        }
        if (result.isNotBlank()) Text(result, color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Hint(
            "In Immich: Account settings \u2192 API keys \u2192 New API key. Tick only memory.read and asset.view, so the key " +
                "can't do anything else even if it were copied. The key is kept encrypted on this tablet and is never " +
                "included in backups or exports."
        )
    }
    SettingsCard {
        ChoiceRow("Photo card", Placement.entries.map { it to it.label }, x.immichPlacement) { v ->
            ExtraPrefs.update { it.copy(immichPlacement = v) }
        }
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Memories from", color = cs.onSurface, fontSize = 15.sp, modifier = Modifier.weight(1f))
            FilterChip(selected = x.immichRange == 0, onClick = { ExtraPrefs.update { it.copy(immichRange = 0) } }, label = { Text("Today") })
            FilterChip(selected = x.immichRange == 1, onClick = { ExtraPrefs.update { it.copy(immichRange = 1) } }, label = { Text("The last 7 days") })
        }
        SliderRow("Next photo every", x.immichSlideSec, 4..60, 2, { "$it s" }) { v -> ExtraPrefs.update { it.copy(immichSlideSec = v) } }
        SliderRow("Card height in the side panel", x.immichCardDp, 140..600, 20, { "$it dp" }) { v -> ExtraPrefs.update { it.copy(immichCardDp = v) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val at = if (st.updatedAt > 0) java.text.SimpleDateFormat(if (Prefs.current.use24h) "HH:mm" else "h:mm a", Locale.US).format(java.util.Date(st.updatedAt)) else ""
            Text(
                when {
                    st.loading -> "Loading\u2026"
                    st.updatedAt == 0L -> "Not loaded yet."
                    else -> "${st.photos.size} photos \u00B7 updated $at"
                } + if (st.status.isNotBlank()) "\n" + st.status else "",
                color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { scope.launch { ImmichMemories.refresh(context, force = true) } }, enabled = !st.loading) { Text("Refresh now") }
        }
        Hint(
            "The list is downloaded once a day (and every 6 hours), and each photo is saved on the tablet after its first " +
                "download, so the slideshow doesn't keep using the network. Tap the card for the big viewer: swipe, pinch or " +
                "double-tap to zoom, and a slideshow button. Videos show as a still picture."
        )
    }
}
