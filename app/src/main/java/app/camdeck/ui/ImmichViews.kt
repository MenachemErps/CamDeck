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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import app.camdeck.info.HebSpan
import app.camdeck.info.HebSpanPrefs
import app.camdeck.info.HebrewDate
import app.camdeck.info.HebrewWeek
import app.camdeck.info.ImmichMemories
import app.camdeck.info.PhotoCheckPrefs
import app.camdeck.info.PhotoFiles
import app.camdeck.info.PhotoGuard
import app.camdeck.info.PhotoLabelPrefs
import app.camdeck.info.PhotoLabels
import app.camdeck.info.PhotoRules
import app.camdeck.info.PhotoSource
import app.camdeck.info.PhotoSourcePrefs
import app.camdeck.util.NetworkMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// Material 3 pass (Dec 16): the viewer's slideshow pause is an icon with a name (it was two text bars with no name); its info button has the 48 dp touch area
// (it was forced to 36 dp); Hide says which picture it hides; Remove key (deletes the key and the saved pictures), Stop using the private album and
// Show all again (both can bring pictures back onto the dashboard) ask first; the private album rows are buttons with a 48 dp area.

private fun yearsText(p: ImmichMemories.Photo): String = when (val y = p.yearsAgo) {
    0 -> "Earlier this year"
    1 -> "1 year ago"
    else -> "$y years ago"
}

private fun takenText(p: ImmichMemories.Photo): String {
    val d = try { LocalDate.parse(p.takenAt.take(10)) } catch (_: Exception) { null } ?: return ""
    return d.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))
}

private fun headline(p: ImmichMemories.Photo): String {
    // Hebrew-date mode: the Hebrew date it was taken on, then how many Hebrew years ago.
    if (p.hy > 0) {
        val label = HebrewDate.label(p.hd, p.hm, p.hy, Prefs.current.hebrewDateHebrew)
        return Bidi.ltrLine(label + " \u00B7 " + yearsText(p))
    }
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
        value = ImmichMemories.image(context, id, false, 360)
        ImmichMemories.image(context, id, true, bigPx)?.let { value = it }
    }
    return b
}

/**
 * The photo tile. Material 3 (Dec 14): the same 28 dp corner and plain tonal surface, with no outline, as the clock, weather, zmanim and calendar tiles
 * (it was the 20 dp corner with a hairline border, the only tile that looked different); the caption uses the title and body type roles.
 */
@Composable
fun ImmichCard(modifier: Modifier) {
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val st by ImmichMemories.state.collectAsState()
    val keyTick by ImmichMemories.keyTick.collectAsState()
    val online by NetworkMonitor.online.collectAsState()
    remember { HebSpanPrefs.load(); PhotoSourcePrefs.load(); true }
    val span by HebSpanPrefs.span.collectAsState()
    val srcCfg by PhotoSourcePrefs.config.collectAsState()
    val immichSource = srcCfg.source == PhotoSource.IMMICH
    val configured = remember(keyTick, x.immichUrl, srcCfg) { ImmichMemories.configured() }
    LaunchedEffect(x.immichUrl, x.immichRange, x.immichMode, x.immichCheck, keyTick, online, srcCfg.source) {
        // The Photo check's remembered answers were made with other rules (a rule changed, or an app update changed them): every
        // picture is checked again once, before the usual updates go on. Marked only after that update ran.
        if (x.immichCheck && PhotoCheckPrefs.needsRecheck()) {
            val tag = PhotoCheckPrefs.config.value.tag()
            ImmichMemories.forgetChecks()
            ImmichMemories.refresh(context, force = true)
            PhotoCheckPrefs.markChecked(tag)
        }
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
    val shape = MaterialTheme.shapes.extraLarge
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable(enabled = photos.isNotEmpty(), onClickLabel = "Open photo memories") {
            openId = photos.getOrNull(index.coerceAtMost(photos.lastIndex))?.id
        }) {
        when {
            !configured -> CardNote(
                if (immichSource) "Photos from Immich" else "Photos",
                if (immichSource) "Finish setting it up in Settings \u2192 Photos." else PhotoFiles.notConfiguredText(srcCfg)
            )
            photos.isEmpty() -> CardNote(
                if (st.loading) "Loading photos\u2026"
                else if (!immichSource) "No photos found"
                else if (x.immichMode == 1) "No photos for this Hebrew date"
                else if (x.immichRange == 1) "No memories this week" else "No memories today",
                st.status.ifBlank {
                    if (!immichSource) "Nothing was found in that folder."
                    else if (x.immichMode == 1) {
                        if (span == HebSpan.DAY) "Nothing in Immich was taken on this Hebrew date in earlier years."
                        else "Nothing in Immich was taken on this Hebrew date, or the days around it, in earlier years."
                    } else "Immich has no featured memories for this period."
                }
            )
            else -> {
                val p = photos[index.coerceIn(0, photos.lastIndex)]
                Crossfade(targetState = p, modifier = Modifier.fillMaxSize(), animationSpec = tween(1200), label = "memory") { ph ->
                    KenBurns(ph, x.immichSlideSec)
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                    .padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(headline(p), color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = listOf(takenText(p), p.place).filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                    if (sub.isNotBlank()) Text(sub, color = Color(0xFFEEEEEE), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (photos.size > 1) Text("${index.coerceAtMost(photos.lastIndex) + 1} / ${photos.size}", color = Color.White, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).background(Color(0xB3000000), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 3.dp))
            }
        }
    }
}

@Composable
private fun CardNote(title: String, text: String) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
        Text(title, color = Palette.Text, style = MaterialTheme.typography.titleSmall)
        Text(text, color = Palette.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun KenBurns(p: ImmichMemories.Photo, seconds: Int) {
    val bmp = rememberPhoto(p.id, 1280)
    val zoom = remember(p.id) { Animatable(1f) }
    LaunchedEffect(p.id, seconds) {
        zoom.snapTo(1f)
        zoom.animateTo(1.12f, tween(seconds.coerceIn(4, 60) * 1000 + 1500, easing = LinearEasing))
    }
    Box(Modifier.fillMaxSize()) {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }, contentScale = ContentScale.Crop)
        }
        if (p.isVideo) Row(Modifier.align(Alignment.TopStart).padding(12.dp).background(Color(0xB3000000), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
            Text("Video", color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun ImmichViewer(startId: String, onDismiss: () -> Unit) {
    DeckTextSize(TextArea.PHOTO_VIEWER) { ImmichViewerContent(startId, onDismiss) }
}

/**
 * The photo viewer: a large box over the screen, like the music player and the other detail windows (not the whole screen), so the
 * home screen still shows around it and a tap outside closes it. Top to bottom, nothing on top of the picture:
 *  - one slim header: the date line and where/when it was taken (one line each, shortened if long), the n / total count, a
 *    slideshow button (play, or pause while it runs), Hide, an info button when Picture labels is on (Settings \u2192 Photos), and Close.
 *    Today / This week sit on the same line on a wide screen and on a second slim line on a narrow one (only for Immich's own memories);
 *  - when the info button is on, one slim line of what the tablet recognises in the picture ("Smile 93% \u00B7 Dog 71%");
 *  - the photo, fitted inside its own area (pinch or double-tap to zoom; the zoomed picture stays inside the box);
 *  - the strip of thumbnails. Tap the photo to hide or show the strip and give the photo more room.
 * Hide asks first, then takes the picture off the dashboard for good ([ImmichMemories.hide]); the viewer moves on to the next one.
 * It is the same for pictures from a folder on a network share or on this tablet.
 * The window is a Material 3 dialog surface (28 dp corner, the high container color).
 */
@Composable
private fun ImmichViewerContent(startId: String, onDismiss: () -> Unit) {
    ReturnWhenIdle(Prefs.current.homeReturnSec, minSeconds = 180) { onDismiss() }
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val st by ImmichMemories.state.collectAsState()
    val photos = st.photos
    LaunchedEffect(photos.isEmpty()) { if (photos.isEmpty()) onDismiss() }
    if (photos.isEmpty()) return
    val start = remember(startId) { photos.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { photos.size }
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    var showStrip by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    // The id of the video that is opening or playing (it is streamed, never downloaded), so the slideshow doesn't move on in the middle of it.
    var busyVideo by remember { mutableStateOf<String?>(null) }
    var confirmHide by remember { mutableStateOf<String?>(null) }
    remember { PhotoLabelPrefs.load(); PhotoSourcePrefs.load(); true }
    val labelsOn by PhotoLabelPrefs.on.collectAsState()
    val srcCfg by PhotoSourcePrefs.config.collectAsState()
    val immichSrc = srcCfg.source == PhotoSource.IMMICH
    var showLabels by remember { mutableStateOf(false) }
    val strip = rememberLazyListState()
    LaunchedEffect(pager.currentPage, photos) {
        zoomed = false
        ImmichMemories.warm(context, (1..2).mapNotNull { photos.getOrNull((pager.currentPage + it) % photos.size)?.id })
        if (showStrip) strip.animateScrollToItem((pager.currentPage - 3).coerceIn(0, photos.lastIndex))
    }
    LaunchedEffect(playing, pager.currentPage, photos.size, x.immichSlideSec, busyVideo) {
        if (!playing || photos.size < 2 || busyVideo != null) return@LaunchedEffect
        delay(x.immichSlideSec.coerceIn(4, 60) * 1000L)
        pager.animateScrollToPage((pager.currentPage + 1) % photos.size)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.94f).deckEntry(Unit, .88f).trackTouches(), shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 640.dp
                val page = pager.currentPage.coerceIn(0, photos.lastIndex)
                val cur = photos[page]
                // Today / This week only mean something for Immich's own memories.
                val rangeChips: @Composable () -> Unit = {
                    if (x.immichMode == 0 && immichSrc) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = x.immichRange == 0, onClick = { ExtraPrefs.update { it.copy(immichRange = 0) }; scope.launch { ImmichMemories.refresh(context) } },
                            label = { Text("Today") })
                        FilterChip(selected = x.immichRange == 1, onClick = { ExtraPrefs.update { it.copy(immichRange = 1) }; scope.launch { ImmichMemories.refresh(context) } },
                            label = { Text("This week") })
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(headline(cur), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = listOf(takenText(cur), cur.place, if (cur.isVideo) "Video" else "")
                                .filter { it.isNotBlank() }.joinToString(" \u00B7 ")
                            if (sub.isNotBlank()) Text(sub, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (wide) {
                            Spacer(Modifier.width(8.dp))
                            rangeChips()
                        }
                        if (photos.size > 1) {
                            Text("${page + 1} / ${photos.size}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                            // Play, or pause while the slideshow runs: both are icons with a spoken name (the pause was two text bars with none).
                            IconButton(onClick = { playing = !playing; AppState.touch() }) {
                                if (playing) Icon(MusicIcons.Pause, "Pause slideshow", tint = colors.primary)
                                else Icon(Icons.Filled.PlayArrow, "Play slideshow", tint = colors.primary)
                            }
                        }
                        TextButton(
                            onClick = { playing = false; confirmHide = cur.id; AppState.touch() },
                            modifier = Modifier.semantics { contentDescription = "Hide this picture" }
                        ) { Text("Hide") }
                        // Only when Settings \u2192 Photos \u2192 Picture labels is on: shows or hides the line of labels under this header. The 48 dp touch area it had been
                        // forced out of.
                        if (labelsOn) IconButton(onClick = { showLabels = !showLabels; AppState.touch() }) {
                            Icon(Icons.Filled.Info, "What the tablet recognises in this picture", Modifier.size(20.dp),
                                tint = if (showLabels) colors.primary else colors.onSurfaceVariant)
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close photos") }
                    }
                    if (!wide && x.immichMode == 0 && immichSrc) {
                        Box(Modifier.padding(start = 12.dp, bottom = 2.dp)) { rangeChips() }
                    }
                    if (labelsOn && showLabels) {
                        // One look per picture, only while this line is open (see PhotoLabels).
                        val seen by produceState<PhotoLabels.Result>(PhotoLabels.Result.Looking, cur.id) {
                            value = PhotoLabels.of(context, cur.id)
                        }
                        Text(PhotoLabels.describe(seen), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp))
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).clip(MaterialTheme.shapes.large)
                        .background(Color.Black).clipToBounds()) {
                        HorizontalPager(state = pager, userScrollEnabled = !zoomed,
                            key = { photos.getOrNull(it)?.id ?: it }, modifier = Modifier.fillMaxSize()) { pg ->
                            photos.getOrNull(pg)?.let { p ->
                                if (p.isVideo) VideoPage(
                                    p, current = pg == pager.currentPage,
                                    onTap = { showStrip = !showStrip },
                                    onBusy = { id, busy -> if (busy) busyVideo = id else if (busyVideo == id) busyVideo = null },
                                    still = { VideoStill(p, onTap = { showStrip = !showStrip }) },
                                )
                                else ZoomablePhoto(p, onTap = { showStrip = !showStrip }, onZoom = { z -> if (pg == pager.currentPage) zoomed = z })
                            }
                        }
                    }
                    if (showStrip && photos.size > 1) {
                        LazyRow(state = strip, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(photos, key = { _, p -> p.id }) { i, p ->
                                val firstOfGroup = i == 0 || photos[i - 1].year != p.year || photos[i - 1].forDate != p.forDate
                                StripThumb(p, i == page, if (firstOfGroup) p.year.toString() else null) {
                                    scope.launch { pager.animateScrollToPage(i) }
                                    AppState.touch()
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
    confirmHide?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmHide = null },
            title = { Text("Hide this picture?") },
            text = { Text("It won't show on the dashboard again and is deleted from this tablet. Nothing is changed in Immich or in the folder it came from. You can show hidden pictures again in Settings \u2192 Photos.") },
            confirmButton = {
                TextButton(onClick = {
                    ImmichMemories.hide(context, id)
                    confirmHide = null
                    AppState.touch()
                }) { Text("Hide") }
            },
            dismissButton = { TextButton(onClick = { confirmHide = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StripThumb(p: ImmichMemories.Photo, current: Boolean, label: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(null, p.id) { value = ImmichMemories.image(context, p.id, false, 200) }
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.size(64.dp).clip(shape)
        .border(if (current) 3.dp else 0.dp, if (current) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
        .background(Color(0xFF222222)).clickable(onClickLabel = "Open memory from ${p.year}", role = Role.Button, onClick = onClick)) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (label != null) Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).background(Color(0xB3000000), RoundedCornerShape(bottomEnd = 8.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

/** A video's still picture, fitted in its area (no zoom: a video page has nothing to pan). A tap shows or hides the thumbnail strip. */
@Composable
private fun VideoStill(p: ImmichMemories.Photo, onTap: () -> Unit) {
    val bmp = rememberPhoto(p.id, 2048)
    Box(Modifier.fillMaxSize().pointerInput(p.id) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        else Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

@Composable
private fun ZoomablePhoto(p: ImmichMemories.Photo, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val bmp = rememberPhoto(p.id, 2048)
    var scale by remember(p.id) { mutableFloatStateOf(1f) }
    var offset by remember(p.id) { mutableStateOf(Offset.Zero) }
    val isZoomed = scale > 1.01f
    LaunchedEffect(isZoomed) { onZoom(isZoomed) }
    Box(Modifier.fillMaxSize().pointerInput(p.id) {
        detectTapGestures(onTap = { onTap() }, onDoubleTap = { pos ->
            if (scale > 1.01f) {
                scale = 1f
                offset = Offset.Zero
            } else {
                val s = 2.5f
                val maxX = size.width * (s - 1f) / 2f
                val maxY = size.height * (s - 1f) / 2f
                val o = (Offset(size.width / 2f, size.height / 2f) - pos) * (s - 1f)
                scale = s
                offset = Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
            }
            AppState.touch()
        })
    }.pointerInput(p.id) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } > 1 || scale > 1.01f) {
                    val ns = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                    val pan = event.calculatePan()
                    val maxX = size.width * (ns - 1f) / 2f
                    val maxY = size.height * (ns - 1f) / 2f
                    scale = ns
                    offset = if (ns <= 1.01f) Offset.Zero else Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        else Image(b.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
        }, contentScale = ContentScale.Fit)
    }
}

@Composable
fun ImmichSettings() {
    val context = LocalContext.current
    val x = ExtraPrefs.current
    val scope = rememberCoroutineScope()
    val st by ImmichMemories.state.collectAsState()
    val keyTick by ImmichMemories.keyTick.collectAsState()
    val hiddenN by ImmichMemories.hiddenCount.collectAsState()
    val privAlbum by ImmichMemories.privateAlbum.collectAsState()
    val privProblem by ImmichMemories.privateProblem.collectAsState()
    val checkN by ImmichMemories.checkHidden.collectAsState()
    remember { PhotoLabelPrefs.load(); HebSpanPrefs.load(); PhotoSourcePrefs.load(); PhotoCheckPrefs.load(); true }
    val labelsOn by PhotoLabelPrefs.on.collectAsState()
    val span by HebSpanPrefs.span.collectAsState()
    val spanMin by HebSpanPrefs.min.collectAsState()
    val srcCfg by PhotoSourcePrefs.config.collectAsState()
    val rules by PhotoCheckPrefs.config.collectAsState()
    val immichSource = srcCfg.source == PhotoSource.IMMICH
    LaunchedEffect(Unit) {
        ImmichMemories.loadHiddenCount()
        ImmichMemories.privateAlbumNow()
        ImmichMemories.loadCheckCount()
    }
    // The list is updated once, a moment after the last change to these, never once per step of a slider (each update asks the
    // server a question per earlier year). Not forced: nothing is asked unless one of them really changed the list.
    LaunchedEffect(x.immichHebYears, x.immichHebPerYear, span, spanMin) {
        delay(1_500)
        ImmichMemories.refresh(context)
    }
    // A change to the Photo check's rules checks every picture again once, a moment after the last change (not once per slider step).
    LaunchedEffect(rules, x.immichCheck) {
        if (!x.immichCheck || !PhotoCheckPrefs.needsRecheck()) return@LaunchedEffect
        delay(1_500)
        val tag = rules.tag()
        ImmichMemories.forgetChecks()
        ImmichMemories.refresh(context, force = true)
        PhotoCheckPrefs.markChecked(tag)
    }
    val hasKey = remember(keyTick) { ImmichMemories.hasKey() }
    var url by remember { mutableStateOf(x.immichUrl) }
    var key by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var albums by remember { mutableStateOf<List<ImmichMemories.Album>?>(null) }
    var albumMsg by remember { mutableStateOf("") }
    var albumBusy by remember { mutableStateOf(false) }
    // Asked first: Remove key (it deletes the key and the saved pictures), Stop using the private album and Show all again (either can put pictures
    // back on the dashboard).
    var confirmRemoveKey by remember { mutableStateOf(false) }
    var confirmStopAlbum by remember { mutableStateOf(false) }
    var confirmUnhide by remember { mutableStateOf(false) }
    val albumScroll = rememberScrollState()
    val colors = MaterialTheme.colorScheme
    // Where the pictures come from: Immich, a network folder or a folder on this tablet. The Immich cards below are only for Immich.
    PhotoSourceSettings()
    if (immichSource) {
        SectionHeader("Photos from Immich", "Show Immich's featured memories, or pictures from the same Hebrew date in earlier years. CamDeck does not browse the rest of your library.")
        SettingsCard {
            OutlinedTextField(url, { url = it; AppState.touch() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Immich server address") }, placeholder = { Text("192.168.1.5:2283") })
            OutlinedTextField(key, { key = it; AppState.touch() }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(if (hasKey) "API key (saved; leave empty to keep it)" else "API key") }, visualTransformation = PasswordVisualTransformation())
            FlowRowSimple(listOf<@Composable () -> Unit>(
                { TextButton(onClick = {
                    busy = true
                    result = "Checking\u2026"
                    scope.launch { try { result = ImmichMemories.test(url, key) } finally { busy = false } }
                }, enabled = !busy && url.isNotBlank()) { Text("Test") } },
                { Button(onClick = {
                    ExtraPrefs.update { old -> old.copy(immichUrl = ImmichMemories.cleanUrl(url)) }
                    // An empty field keeps the saved key (saveKey returns true). A key the tablet couldn't store stays in the field.
                    val keySaved = ImmichMemories.saveKey(key)
                    if (keySaved) key = ""
                    result = when {
                        !keySaved -> "The address was saved, but this tablet couldn't store the API key securely. Tap Save again; if it keeps failing, restart the tablet."
                        x.homeGrid -> "Saved. To show Photos, add it from Edit home screen."
                        else -> "Saved. Choose a position for the photo card below."
                    }
                    if (keySaved) scope.launch { ImmichMemories.refresh(context, force = true) }
                }, enabled = !busy && url.isNotBlank() && (hasKey || key.isNotBlank())) { Text("Save") } },
                { if (hasKey) TextButton(onClick = { confirmRemoveKey = true }, enabled = !busy) { Text("Remove key") } }
            ))
            if (result.isNotBlank()) Text(result, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Hint("In Immich, open Account settings \u2192 API keys \u2192 New API key. Select memory.read and asset.view. For Hebrew-date photos also select asset.read, and for a private album (below) album.read. The key stays encrypted on this tablet and is not included in backups or exports.")
        }
        SectionHeader("Which photos")
        SettingsCard {
            ChoiceRow("Show", listOf(0 to "Immich's memories (same English date)", 1 to "Same Hebrew date in earlier years"), x.immichMode) { v ->
                ExtraPrefs.update { it.copy(immichMode = v) }
                scope.launch { ImmichMemories.refresh(context, force = true) }
            }
            if (x.immichMode == 1) {
                SliderRow("Look back", x.immichHebYears, 3..40, 1, { "$it years" }) { v ->
                    ExtraPrefs.update { it.copy(immichHebYears = v) }
                }
                SliderRow("Most pictures from one year", x.immichHebPerYear, 1..20, 1, { "$it" }) { v ->
                    ExtraPrefs.update { it.copy(immichHebPerYear = v) }
                }
                ChoiceRow(
                    "Pictures from",
                    listOf(
                        HebSpan.DAY to "That day only",
                        HebSpan.FALLBACK to "That day, or the week around it if there are few",
                        HebSpan.WEEK to "The week around that day",
                    ),
                    span
                ) { v -> HebSpanPrefs.setSpan(v) }
                if (span == HebSpan.FALLBACK) {
                    SliderRow("Use the week when the day has fewer than", spanMin, HebrewWeek.MIN_RANGE, 1, { "$it pictures" }) { v ->
                        HebSpanPrefs.setMin(v)
                    }
                }
                if (st.hebrew && st.hebWeek) {
                    Hint("Right now: the week around this date is shown. Each picture says which Hebrew date it was taken on.")
                }
                Hint("CamDeck works out the English date of today's Hebrew date in each earlier year, then asks Immich for the pictures taken that day. A Hebrew day runs from the evening before, following Clock \u2192 Moves to the next day, but the pictures on the dashboard change at midnight so they don't swap while you're looking at them in the evening. It asks once a day, one small question per year, with a short pause between them, and skips years before your oldest picture. If one year has more pictures than the limit above, they are spread evenly across the day. A date that doesn't exist in some year (30 Cheshvan, 30 Kislev) is skipped for that year. " +
                    "Pictures from: when the day itself gives few pictures (fewer than the number above), the week around the date (three days either side) is used instead, or always if you choose that. The week is asked as one question per year, so it adds at most one more question per year, and only on a day that came up short. The list updates once, a moment after you stop changing these.")
            } else {
                ChoiceRow("Memories from", listOf(0 to "Today", 1 to "The last 7 days"), x.immichRange) { range ->
                    ExtraPrefs.update { it.copy(immichRange = range) }
                }
            }
        }
        SectionHeader("Private album", "Pictures that are for the family only, kept off the dashboard.")
        SettingsCard {
            Text(
                privAlbum?.let { "Never shown: everything in \u201C${it.name}\u201D (${it.count} ${if (it.count == 1) "picture" else "pictures"})." }
                    ?: "No album chosen.",
                color = Palette.Text, style = MaterialTheme.typography.bodyLarge
            )
            if (privAlbum != null && privProblem.isNotBlank()) {
                Text(privProblem, color = colors.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
            FlowRowSimple(listOf<@Composable () -> Unit>(
                { FilledTonalButton(onClick = {
                    albumBusy = true
                    albumMsg = "Loading albums\u2026"
                    scope.launch {
                        try {
                            val (list, err) = ImmichMemories.listAlbums()
                            albums = list
                            albumMsg = err ?: if (list.isEmpty()) "No albums on the server yet. Create one in Immich first." else "Tap the album to keep off the dashboard."
                        } finally { albumBusy = false }
                    }
                }, enabled = !albumBusy && hasKey) { Text(if (privAlbum == null) "Choose album" else "Change album") } },
                { if (privAlbum != null) TextButton(onClick = { confirmStopAlbum = true }, enabled = !albumBusy) { Text("Stop using it") } },
            ))
            albums?.takeIf { it.isNotEmpty() }?.let { list ->
                Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(albumScroll)) {
                    list.forEach { a ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (a.id == privAlbum?.id) colors.secondaryContainer else colors.surfaceContainerHighest)
                            .clickable(enabled = !albumBusy, role = Role.Button, onClickLabel = "Keep \u201C${a.name}\u201D off the dashboard") {
                                albumBusy = true
                                albumMsg = "Reading \u201C${a.name}\u201D\u2026"
                                scope.launch {
                                    try {
                                        albumMsg = ImmichMemories.setPrivateAlbum(context, a)
                                        albums = null
                                    } finally { albumBusy = false }
                                }
                            }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(a.name, color = colors.onSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${a.count}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (albumMsg.isNotBlank()) Text(albumMsg, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Hint(
                "Put the pictures that are only for the family (swimming, bath time and the like) into one album in Immich, for " +
                    "example \u201CNot on dashboard\u201D, and choose it here. CamDeck reads only that album's list of pictures, each time it " +
                    "updates the photos, and never shows any of them. Pictures you add to the album later go at the next update (or tap " +
                    "Refresh now). If the album can't be read the first time, no photos are shown until it can be. If it is deleted later, " +
                    "the pictures that were in it stay off and this card says so. The API key needs album.read for this."
            )
        }
    }
    SectionHeader("Photo check", "Looks at each picture on this tablet before it is shown and keeps swimming, bathing and similar pictures off.")
    SettingsCard {
        ChoiceRow("Photo check", listOf(false to "Off", true to "On"), x.immichCheck) { on ->
            ExtraPrefs.update { it.copy(immichCheck = on) }
            scope.launch {
                if (!on) PhotoGuard.release()
                ImmichMemories.refresh(context, force = true)
            }
        }
        if (x.immichCheck) {
            SliderRow("How sure before it keeps a picture off", x.immichCheckLevel, 40..90, 5, { "$it%" }) { v ->
                ExtraPrefs.update { it.copy(immichCheckLevel = v) }
                ImmichMemories.forgetChecks()
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    checkN <= 0 -> "No pictures kept off by the check yet."
                    checkN == 1 -> "1 picture kept off by the check."
                    else -> "$checkN pictures kept off by the check."
                }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    ImmichMemories.forgetChecks()
                    scope.launch { ImmichMemories.refresh(context, force = true) }
                }, enabled = !st.loading) { Text("Check again now") }
            }
            ThinDivider()
            Text("Keep off pictures the tablet labels as", color = Palette.Text, style = MaterialTheme.typography.titleSmall)
            PhotoRules.Private.entries.forEach { p ->
                SwitchRow(p.text, null, p !in rules.off) { on ->
                    PhotoCheckPrefs.update { c -> c.copy(off = if (on) c.off - p else c.off + p) }
                }
            }
            Hint("These are the words the tablet's model itself uses for such pictures. Each counts at the level above. Turn one off if it keeps ordinary pictures off (Bathroom, for example).")
            ThinDivider()
            SwitchRow(
                "Strict: bare skin",
                "Also keeps off a picture with a lot of skin and no clothing seen, such as a bath close-up with no tub in it. Some face close-ups are kept off too.",
                rules.bareSkin
            ) { v -> PhotoCheckPrefs.update { it.copy(bareSkin = v) } }
            if (rules.bareSkin) {
                SliderRow("Skin at least", rules.skinPercent, PhotoRules.MIN_SKIN..PhotoRules.MAX_SKIN, 1, { "$it%" }) { v ->
                    PhotoCheckPrefs.update { it.copy(skinPercent = v) }
                }
                SliderRow("Clothing counts from", rules.clothingPercent, PhotoRules.MIN_CLOTHING..PhotoRules.MAX_CLOTHING, 5, { "$it%" }) { v ->
                    PhotoCheckPrefs.update { it.copy(clothingPercent = v) }
                }
                Hint(
                    "Kept off when the tablet says Skin (or Flesh) at least as sure as the first number and no clothing word (Shirt, Sleeve, Dress, " +
                        "Jacket, Hat and the like) at least as sure as the second. Lower skin or higher clothing keeps more off. Turn on Picture labels " +
                        "below to see what it says about a picture."
                )
            }
        }
        Hint(
            "Uses Google ML Kit on this tablet: the pictures never leave it (Google receives only usage statistics about the " +
                "feature). When the photos change (at midnight), the new pictures are checked before they are shown; the old ones stay " +
                "on screen meanwhile. A picture that can't be checked isn't shown. Each picture is checked once and the answer " +
                "remembered; changing what keeps a picture off checks them all again once. Lower = keeps more off (and some ordinary " +
                "pictures too); higher = keeps fewer off. The model describes everyday things, not bath pictures as such, so it can miss " +
                "one: Hide and the private album still work alongside it. When Off, nothing of it runs on the tablet."
        )
    }
    SectionHeader("Picture labels", "A small info button in the photo viewer that shows what the tablet recognises in the picture.")
    SettingsCard {
        SwitchRow("Show picture labels", null, labelsOn) { v ->
            PhotoLabelPrefs.set(v)
            if (!v) PhotoLabels.clear()
        }
        Hint(
            "When on, the photo viewer gets a small info button. Tap it to see the words Google ML Kit puts to the picture on " +
                "this tablet, such as Smile, Dog or Tree, with how sure it is (30% and up). It looks at one picture at a time, " +
                "only while the info is open, and works with the Photo check on or off (the Photo check itself keeps only a " +
                "yes or no for each picture, not these words). The labels are general and can be wrong. The pictures never leave " +
                "the tablet (Google receives only usage statistics about the feature). When Off, nothing of it runs."
        )
    }
    SectionHeader("Hidden pictures")
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                hiddenN <= 0 -> "No pictures hidden."
                hiddenN == 1 -> "1 picture hidden from the dashboard."
                else -> "$hiddenN pictures hidden from the dashboard."
            }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { confirmUnhide = true }, enabled = hiddenN > 0 && !st.loading) { Text("Show all again") }
        }
        Hint("Open a photo and tap Hide to keep it off the dashboard for good, for example private family pictures. It is deleted from this tablet and never shown again; nothing is changed in Immich or in the folder it came from. Pictures you lock or hide in Immich itself are never shown by CamDeck either.")
    }
    SectionHeader("Slideshow")
    SettingsCard {
        SliderRow("Next photo every", x.immichSlideSec, 4..60, 2, { "$it s" }) { v -> ExtraPrefs.update { it.copy(immichSlideSec = v) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val at = if (st.updatedAt > 0) java.text.SimpleDateFormat(if (Prefs.current.use24h) "HH:mm" else "h:mm a", Locale.US).format(java.util.Date(st.updatedAt)) else ""
            Text(when {
                st.loading -> "Loading\u2026"
                st.updatedAt == 0L -> "Not loaded yet."
                else -> "${st.photos.size} photos \u00B7 updated $at"
            } + if (st.status.isNotBlank()) "\n" + st.status else "", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { scope.launch { ImmichMemories.refresh(context, force = true) } }, enabled = !st.loading) { Text("Refresh now") }
        }
        Hint("Photos are cached after the first download. Tap a photo to open the viewer, then swipe or pinch to zoom. Tap the photo to hide or show the thumbnails. A video shows its picture; open it in the viewer and tap play (it plays straight from Immich without being saved, without sound until you tap the speaker).")
    }
    SectionHeader("Home screen")
    SettingsCard {
        if (x.homeGrid) {
            Hint("Use Edit home screen to add, move, remove or resize Photos. Without a Photos tile, nothing here runs or downloads. Your classic placement and height are kept for when you switch back.")
        } else {
            ChoiceRow("Photo card position", Placement.entries.map { it to it.label }, x.immichPlacement) { v ->
                ExtraPrefs.update { it.copy(immichPlacement = v) }
            }
            if (x.immichPlacement == Placement.SIDE && Prefs.current.cardHeights["photos"] == null) {
                SliderRow("Default side-panel height", x.immichCardDp, 140..600, 20, { "$it dp" }) { v ->
                    ExtraPrefs.update { it.copy(immichCardDp = v) }
                }
            } else if (x.immichPlacement == Placement.SIDE) {
                Hint("A custom height is set in Screen layout \u2192 Classic card sizes.")
            }
            if (x.immichPlacement == Placement.OFF) Hint("Hidden: the photo card is off and nothing here runs or downloads.")
        }
    }
    if (confirmRemoveKey) {
        AlertDialog(
            onDismissRequest = { confirmRemoveKey = false },
            title = { Text("Remove the Immich key?") },
            text = {
                Text(
                    "The saved API key is deleted from this tablet, and so are the pictures saved here, so the photo card goes empty. Nothing is changed in Immich. " +
                        "The Immich key isn't in any CamDeck backup, so to show photos again you need a new key from Immich (Account settings \u2192 API keys)."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoveKey = false
                    ImmichMemories.forget()
                    ImmichMemories.clearPictures(context)
                    result = "Key removed and saved photos deleted."
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveKey = false }) { Text("Cancel") } },
        )
    }
    if (confirmStopAlbum) {
        AlertDialog(
            onDismissRequest = { confirmStopAlbum = false },
            title = { Text("Stop keeping the private album off?") },
            text = {
                Text(
                    "The pictures in \u201C${privAlbum?.name ?: "the album"}\u201D can show on the dashboard again from the next update. " +
                        "Nothing is changed in Immich. Choose the album again to keep them off."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmStopAlbum = false
                    albumBusy = true
                    scope.launch {
                        try {
                            albumMsg = ImmichMemories.setPrivateAlbum(context, null)
                            albums = null
                            ImmichMemories.refresh(context, force = true)
                        } finally { albumBusy = false }
                    }
                }) { Text("Stop using it") }
            },
            dismissButton = { TextButton(onClick = { confirmStopAlbum = false }) { Text("Keep it") } },
        )
    }
    if (confirmUnhide) {
        AlertDialog(
            onDismissRequest = { confirmUnhide = false },
            title = { Text("Show all hidden pictures again?") },
            text = {
                Text(
                    "The $hiddenN hidden ${if (hiddenN == 1) "picture" else "pictures"} can show on the dashboard again (they were deleted from this tablet, so " +
                        "they are downloaded again). Hide each one again from the photo viewer to keep it off."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnhide = false
                    ImmichMemories.unhideAll()
                    scope.launch { ImmichMemories.refresh(context, force = true) }
                }) { Text("Show all") }
            },
            dismissButton = { TextButton(onClick = { confirmUnhide = false }) { Text("Cancel") } },
        )
    }
}
