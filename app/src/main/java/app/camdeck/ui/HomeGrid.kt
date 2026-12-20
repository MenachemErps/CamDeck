@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.camdeck.ui

import android.appwidget.AppWidgetManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import app.camdeck.AppState
import app.camdeck.data.*
import app.camdeck.kiosk.CrashGuard
import app.camdeck.music.ShabbosGuard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun classicCards(s: AppSettings): List<String> =
    (panelItems(s, Placement.SIDE) + panelItems(s, Placement.TOP) + panelItems(s, Placement.BOTTOM)).map { it.sizeKey }.distinct()

/**
 * The saved tiles, without any whose key is no longer valid. That is how retired tiles (the old "zemer" tile; Zemer is now a tab of
 * the music player) disappear from a saved layout without a migration.
 *
 * [shabbos]: the Shabbos layout, when it is turned on and has been set up; otherwise the weekday one. So an untouched Shabbos layout
 * is simply the weekday layout, and editing it the first time starts from a copy of it.
 */
internal fun homeTiles(s: AppSettings, x: Extras, shabbos: Boolean = false): List<HomeTile> {
    val valid = HomeLayout.BUILT_IN.toSet() + s.widgets.map { "w${it.id}" }
    if (shabbos && x.shabbosLayout) {
        val own = x.shabbosTiles.filter { it.key in valid }
        if (own.isNotEmpty()) return own
    }
    val stored = x.homeTiles.filter { it.key in valid }
    return if (stored.isEmpty()) HomeLayout.classic(s, classicCards(s)) else stored
}

private fun tileTitle(key: String, context: android.content.Context): String {
    val id = key.takeIf { it.startsWith("w") }?.removePrefix("w")?.toIntOrNull() ?: return HomeLayout.title(key)
    val label = try { AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.loadLabel(context.packageManager) } catch (_: Exception) { null }
    return label?.let { "Widget: $it" } ?: "Widget #$id"
}

private fun tileIcon(key: String) = when (key) {
    "camera", "music" -> Icons.Filled.PlayArrow
    "clock", "month" -> Icons.Filled.DateRange
    "weather" -> Icons.Filled.LocationOn
    "agenda" -> Icons.Filled.List
    "zmanim" -> Icons.Filled.Star
    "photos" -> Icons.Filled.FavoriteBorder
    "kasa" -> Icons.Filled.Settings
    else -> Icons.Filled.Home
}

private val RESET_ON_IDLE = setOf("month", "agenda", "weather", "zmanim")
private enum class DragMode { MOVE, RESIZE }

private class GridDrag {
    var key by mutableStateOf<String?>(null)
    var mode by mutableStateOf(DragMode.MOVE)
    var start: HomeTile? = null
    var dx by mutableFloatStateOf(0f)
    var dy by mutableFloatStateOf(0f)
    var stepX = 1f
    var stepY = 1f

    fun reset() {
        key = null
        start = null
        dx = 0f
        dy = 0f
    }

    fun target(): HomeTile? {
        val st = start ?: return null
        if (key == null) return null
        val cx = (dx / stepX).roundToInt()
        val cy = (dy / stepY).roundToInt()
        return when (mode) {
            DragMode.MOVE -> HomeLayout.clamp(st.copy(x = st.x + cx, y = st.y + cy))
            DragMode.RESIZE -> HomeLayout.clamp(st.copy(w = (st.w + cx).coerceAtMost(HomeLayout.COLS - st.x), h = st.h + cy))
        }
    }
}

/**
 * Dashboard grid. The fixed camera column keeps its composition while edit mode opens.
 *
 * With the Shabbos layout on (Settings → Appearance → Home screen), a second saved grid is shown from shortly before candle
 * lighting until after havdalah on Shabbos and Yom Tov ([ShabbosGuard.windowNow], the same times as the music lock, whether or
 * not that lock is on). It is checked every 30 seconds, which costs nothing: the Shabbos windows are worked out once a day.
 * Edit mode edits the layout that is showing; with the Shabbos layout on, the toolbar has a Weekday / Shabbos choice so either
 * one can be set up at any time. Switching keeps the changes made to the layout you leave.
 *
 * Material 3 pass (Dec 16): the Edit button and each card's Remove button have the 48 dp touch area (they were 36 and 32 dp: the
 * picture keeps its size, the area around it is what grew); edit mode's text uses the theme's text styles instead of fixed sizes; the
 * layout rows say what a tap does.
 */
@Composable
fun HomeGrid(
    activity: MainActivity,
    settings: AppSettings,
    cams: List<CameraConfig>,
    focusedId: String?,
    onFocus: (String?) -> Unit,
    updateReady: Boolean,
    setupIncomplete: Boolean,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val x = ExtraPrefs.current
    var editing by remember { mutableStateOf(false) }
    var editShabbos by remember { mutableStateOf(false) }
    val shabbosNow by produceState(false, x.shabbosLayout) {
        while (true) {
            value = ExtraPrefs.current.shabbosLayout && ShabbosGuard.windowNow() != null
            delay(30_000)
        }
    }
    val saved = homeTiles(settings, x, if (editing) editShabbos else shabbosNow)
    var askPin by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showPresets by remember { mutableStateOf(false) }
    val draft = remember { mutableStateOf(saved) }
    val undo = remember { mutableStateListOf<List<HomeTile>>() }
    val drag = remember { GridDrag() }
    val fixedScroll = rememberScrollState()
    val leftScroll = rememberScrollState()
    val rightScroll = rememberScrollState()

    fun startEditing() {
        editShabbos = ExtraPrefs.current.shabbosLayout && shabbosNow
        draft.value = homeTiles(settings, ExtraPrefs.current, editShabbos)
        undo.clear()
        editing = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    fun requestEdit() { if (settings.pin.isBlank()) startEditing() else askPin = true }
    fun commit(next: List<HomeTile>) {
        if (next == draft.value) return
        undo.add(draft.value)
        if (undo.size > 30) undo.removeAt(0)
        draft.value = next
    }
    // The zmanim card and the clock share one list of zmanim fields. They follow whether any layout in use has the card, so a
    // card in the Shabbos layout isn't left empty because the weekday one has none.
    fun anyZmanim(e: Extras): Boolean = homeTiles(settings, e).any { it.key == "zmanim" } ||
        (e.shabbosLayout && homeTiles(settings, e, true).any { it.key == "zmanim" })
    fun persist(shabbos: Boolean, tiles: List<HomeTile>) {
        val hadZmanim = anyZmanim(ExtraPrefs.current)
        ExtraPrefs.update { if (shabbos) it.copy(shabbosTiles = tiles) else it.copy(homeTiles = tiles) }
        val hasZmanim = anyZmanim(ExtraPrefs.current)
        if (hadZmanim && !hasZmanim) zmanimTo(ZSpot.CLOCK, onlyFrom = ZSpot.CARD)
        if (!hadZmanim && hasZmanim) {
            val fields = Prefs.current.zFields.ifEmpty { DEFAULT_ZFIELDS }
            if (fields.none { it.spot == ZSpot.CARD }) zmanimTo(ZSpot.CARD)
        }
    }
    fun save() {
        persist(editShabbos, draft.value)
        editing = false
        showAdd = false
        showPresets = false
        drag.reset()
    }
    fun switchTarget(toShabbos: Boolean) {
        if (toShabbos == editShabbos) return
        persist(editShabbos, draft.value)
        editShabbos = toShabbos
        draft.value = homeTiles(settings, ExtraPrefs.current, toShabbos)
        undo.clear()
        drag.reset()
    }

    if (editing) ReturnWhenIdle(if (settings.homeReturnSec > 0) settings.homeReturnSec else 600, minSeconds = 120) { save() }
    if (askPin) {
        ReturnWhenIdle(60) { askPin = false }
        PinDialog(expected = settings.pin, onSuccess = { askPin = false; startEditing() }, onDismiss = { askPin = false })
    }

    var idleEpoch by remember { mutableIntStateOf(0) }
    LaunchedEffect(editing, settings.homeReturnSec) {
        if (editing) return@LaunchedEffect
        fixedScroll.scrollTo(0)
        val limitMs = (if (settings.homeReturnSec > 0) settings.homeReturnSec else 90).coerceAtLeast(20) * 1000L
        var reset = false
        while (true) {
            delay(3_000)
            if (AppState.idleMs() > limitMs) {
                for (st in listOf(fixedScroll, leftScroll, rightScroll)) {
                    if (st.value > 0 && !st.isScrollInProgress) launch { st.animateScrollTo(0) }
                }
                if (!reset) { reset = true; idleEpoch++ }
            } else reset = false
        }
    }
    val tiles = if (editing) draft.value else saved
    val target = if (editing) drag.target() else null
    val shown = if (target != null) HomeLayout.place(tiles, target) else tiles
    LaunchedEffect(target?.x, target?.y, target?.w, target?.h) {
        if (target != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    BoxWithConstraints(modifier.fillMaxSize().homeBackdrop()) {
        val standard = standardExpressive
        val roomy = standard && maxWidth >= 840.dp && maxHeight >= 540.dp
        val pad = if (roomy) 12.dp else 8.dp
        val gap = minOf(if (roomy) 10.dp else 8.dp, maxWidth / (HomeLayout.COLS * 2), maxHeight / (HomeLayout.ROWS * 2))
        val colW = ((maxWidth - pad * 2 - gap * (HomeLayout.COLS - 1)) / HomeLayout.COLS).coerceAtLeast(1.dp)
        val rowH = ((maxHeight - pad * 2 - gap * (HomeLayout.ROWS - 1)) / HomeLayout.ROWS).coerceAtLeast(1.dp)
        val screenH = maxHeight
        drag.stepX = with(density) { (colW + gap).toPx() }
        drag.stepY = with(density) { (rowH + gap).toPx() }
        fun px(col: Int): Dp = pad + (colW + gap) * col
        fun py(row: Int): Dp = pad + (rowH + gap) * row
        fun pw(cols: Int): Dp = colW * cols + gap * (cols - 1)
        fun ph(rs: Int): Dp = rowH * rs + gap * (rs - 1)
        fun canvasH(rows: Int): Dp = pad * 2 + rowH * rows + gap * (rows - 1)

        val regions = if (editing) null else HomeLayout.regions(shown)
        val fixedTiles = regions?.fixed ?: shown
        val fixedRows = if (editing) HomeLayout.rowsUsed(shown) + 4 else HomeLayout.rowsUsed(fixedTiles)
        val fixedScrolls = regions == null || regions.fixedOverflows
        val longPress = Modifier.pointerInput(editing, settings.pin) {
            detectTapGestures(onLongPress = { if (!editing) requestEdit() })
        }

        @Composable
        fun Tile(t: HomeTile, originX: Dp, originY: Dp) {
            val dragging = drag.key == t.key
            val ax by animateDpAsState(px(t.x) - originX, spring(stiffness = 500f), label = "x")
            val ay by animateDpAsState(py(t.y) - originY, spring(stiffness = 500f), label = "y")
            // The lambda form reads the animated position while placing the tile, so a moving tile is only re-placed, not rebuilt.
            Box(Modifier.zIndex(if (dragging) 2f else 0f).offset { IntOffset(ax.roundToPx(), ay.roundToPx()) }.size(pw(t.w), ph(t.h))) {
                key(if (t.key in RESET_ON_IDLE) idleEpoch else 0) {
                    HomeTileTextSize(t.key) {
                        TileContent(t, activity, settings, cams, focusedId, onFocus, updateReady, setupIncomplete, onOpenSettings,
                            pw(t.w), ph(t.h), Modifier.fillMaxSize())
                    }
                }
                if (editing) {
                    fun start(mode: DragMode) {
                        drag.start = draft.value.firstOrNull { it.key == t.key }
                        drag.mode = mode
                        drag.dx = 0f
                        drag.dy = 0f
                        drag.key = t.key
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    EditOverlay(title = tileTitle(t.key, context), lifted = dragging,
                        onMoveStart = { start(DragMode.MOVE) }, onResizeStart = { start(DragMode.RESIZE) },
                        onDrag = { d -> drag.dx += d.x; drag.dy += d.y; AppState.touch() },
                        onDrop = { drag.target()?.let { commit(HomeLayout.place(draft.value, it)) }; drag.reset() },
                        onCancel = { drag.reset() }, onRemove = { commit(draft.value.filter { it.key != t.key }) })
                }
            }
        }

        @Composable
        fun SideColumn(list: List<HomeTile>, fixed: List<HomeTile>, from: Int, to: Int, state: ScrollState) {
            if (list.isEmpty() || to <= from) return
            val firstY = list.minOf { it.y }
            val topRow = fixed.filter { it.x < to && from < it.right && it.bottom <= firstY }.maxOfOrNull { it.bottom } ?: 0
            val originX = px(from) - pad
            val originY = if (topRow == 0) 0.dp else py(topRow) - pad
            val contentH = py(list.maxOf { it.bottom }) - gap + pad - originY
            Box(Modifier.offset(originX, originY).width(pw(to - from) + pad * 2).height((screenH - originY).coerceAtLeast(0.dp))) {
                Box(Modifier.fillMaxSize().verticalScroll(state)) {
                    Box(Modifier.fillMaxWidth().height(contentH).then(longPress)) {
                        list.forEach { t -> key(t.key) { Tile(t, originX, originY) } }
                    }
                }
                if (state.value > 0) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(18.dp)
                    .background(Brush.verticalGradient(listOf(Palette.Bg.copy(alpha = 0.8f), Color.Transparent))))
                if (state.value < state.maxValue) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Bg.copy(alpha = 0.85f)))))
            }
        }

        Box(Modifier.fillMaxSize().verticalScroll(fixedScroll, enabled = fixedScrolls)) {
            Box(Modifier.fillMaxWidth().height(maxOf(canvasH(fixedRows), if (fixedScrolls) 0.dp else screenH))
                .then(if (editing) Modifier.gridDots(pad, colW, rowH, gap, fixedRows) else Modifier).then(longPress)) {
                if (target != null) {
                    Box(Modifier.offset(px(target.x), py(target.y)).size(pw(target.w), ph(target.h)).clip(RoundedCornerShape(if (expressive) 28.dp else 24.dp))
                        .background(Palette.Accent.copy(alpha = 0.12f)).drawBehind {
                            drawRoundRect(color = Palette.Accent, cornerRadius = androidx.compose.ui.geometry.CornerRadius((if (expressive) 28.dp else 24.dp).toPx()),
                                style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))))
                        })
                }
                fixedTiles.forEach { t -> key(t.key) { Tile(t, 0.dp, 0.dp) } }
                val st = drag.start
                if (editing && st != null && drag.key != null) {
                    val gx = px(st.x) + with(density) { if (drag.mode == DragMode.MOVE) drag.dx.toDp() else 0.dp }
                    val gy = py(st.y) + with(density) { if (drag.mode == DragMode.MOVE) drag.dy.toDp() else 0.dp }
                    val gw = pw(st.w) + with(density) { if (drag.mode == DragMode.RESIZE) drag.dx.toDp() else 0.dp }
                    val gh = ph(st.h) + with(density) { if (drag.mode == DragMode.RESIZE) drag.dy.toDp() else 0.dp }
                    Box(Modifier.zIndex(3f).offset(gx, gy).size(gw.coerceAtLeast(colW), gh.coerceAtLeast(rowH))
                        .border(2.dp, Palette.Accent, RoundedCornerShape(if (expressive) 28.dp else 24.dp)).background(Palette.Accent.copy(alpha = 0.10f), RoundedCornerShape(if (expressive) 28.dp else 24.dp)),
                        contentAlignment = Alignment.Center) {
                        drag.target()?.let { tt ->
                            Text("${tt.w} \u00D7 ${tt.h}", color = Palette.Text, style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.background(Palette.Surface.copy(alpha = 0.85f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                    }
                }
            }
        }
        if (regions != null) {
            SideColumn(regions.left, regions.fixed, 0, regions.endLeft, leftScroll)
            SideColumn(regions.right, regions.fixed, regions.startRight, HomeLayout.COLS, rightScroll)
        }
        // The settings gear always sits in the top-right corner of the screen, over whichever tile is there (the weather tile in
        // the usual layout). It is drawn above the tiles, so it needs no room in the clock tile.
        if (!editing && standard) {
            HomeTools(setupIncomplete, onOpenSettings, { requestEdit() },
                Modifier.align(Alignment.TopEnd).padding(6.dp).zIndex(4f))
        } else if (!editing) {
            GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).zIndex(4f).alpha(0.75f))
        }
        if (!editing && !standard) {
            val colors = MaterialTheme.colorScheme
            // 48 dp touch area; the round button inside it is the 36 dp it was.
            Box(Modifier.align(Alignment.BottomEnd).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Edit the home screen") { requestEdit() },
                contentAlignment = Alignment.Center) {
                Surface(shape = CircleShape, color = colors.secondaryContainer.copy(alpha = 0.9f), contentColor = colors.onSecondaryContainer,
                    modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Edit, "Edit home screen", Modifier.size(18.dp)) }
                }
            }
        }
        AnimatedVisibility(visible = editing, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).zIndex(5f)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (x.shabbosLayout) LayoutChoice(editShabbos) { switchTarget(it) }
                EditToolbar(canUndo = undo.isNotEmpty(), onAdd = { showAdd = true },
                    onUndo = { if (undo.isNotEmpty()) draft.value = undo.removeAt(undo.lastIndex) },
                    onTidy = { commit(HomeLayout.tidy(draft.value)) }, onLayouts = { showPresets = true },
                    onCancel = { editing = false; drag.reset() }, onDone = { save() })
            }
        }
    }
    if (showAdd) {
        val available = (HomeLayout.BUILT_IN + settings.widgets.map { "w${it.id}" }).filter { k -> draft.value.none { it.key == k } }
        AddTileDialog(available, { k -> tileTitle(k, context) }, onPick = { k ->
            commit(HomeLayout.add(draft.value, k)); showAdd = false
        }, onDismiss = { showAdd = false })
    }
    if (showPresets) {
        PresetDialog(onPick = { p ->
            val cards = draft.value.map { it.key }.filter { it != "camera" && it != "clock" }.ifEmpty { classicCards(settings) }
            commit(HomeLayout.preset(p, settings, cards)); showPresets = false
        }, onDismiss = { showPresets = false })
    }
}

/** Weekday / Shabbos: which layout edit mode is changing. Shown only with the Shabbos layout turned on. */
@Composable
private fun LayoutChoice(shabbos: Boolean, onPick: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 6.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Editing", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            FilterChip(selected = !shabbos, onClick = { onPick(false) }, label = { Text("Weekday") })
            FilterChip(selected = shabbos, onClick = { onPick(true) }, label = { Text("Shabbos & Yom Tov") })
        }
    }
}

private fun zmanimTo(spot: ZSpot, onlyFrom: ZSpot? = null) {
    Prefs.update { st ->
        val base = st.zFields.ifEmpty { DEFAULT_ZFIELDS }
        st.copy(zFields = base.map { f -> if (onlyFrom == null || f.spot == onlyFrom) f.copy(spot = spot) else f },
            zPlacement = if (spot == ZSpot.CARD && st.zPlacement == Placement.OFF) Placement.SIDE else st.zPlacement)
    }
}

private fun Modifier.homeBackdrop(): Modifier = background(Palette.Bg).drawBehind {
    drawRect(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.14f), Color.Transparent),
        center = Offset(size.width * 0.08f, 0f), radius = size.maxDimension * 0.7f))
    drawRect(Brush.radialGradient(listOf(Palette.Accent2.copy(alpha = 0.12f), Color.Transparent),
        center = Offset(size.width * 0.95f, size.height), radius = size.maxDimension * 0.6f))
}

private fun Modifier.gridDots(pad: Dp, colW: Dp, rowH: Dp, gap: Dp, rows: Int): Modifier = drawBehind {
    val p = pad.toPx()
    val sx = (colW + gap).toPx()
    val sy = (rowH + gap).toPx()
    val c = Palette.TextDim.copy(alpha = 0.3f)
    for (r in 0..rows) for (col in 0..HomeLayout.COLS) {
        drawCircle(c, radius = 1.6.dp.toPx(), center = Offset(p + col * sx - gap.toPx() / 2, p + r * sy - gap.toPx() / 2))
    }
}

@Composable
private fun TileContent(t: HomeTile, activity: MainActivity, settings: AppSettings, cams: List<CameraConfig>, focusedId: String?,
    onFocus: (String?) -> Unit, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, tileW: Dp, tileH: Dp, modifier: Modifier) {
    when (t.key) {
        "camera" -> Box(modifier) {
            CameraArea(cams, focusedId, onFocus, settings, t.w >= t.h, onOpenSettings, Modifier.fillMaxSize())
            ZmanimUnderFeed(settings, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp), overlay = true)
        }
        "clock" -> if (tileH >= 150.dp && tileW < tileH * 2.6f) {
            BigClockTile(settings, updateReady, setupIncomplete, onOpenSettings, modifier)
        } else ClockTileBar(settings, updateReady, setupIncomplete, onOpenSettings, modifier)
        "kasa" -> KasaTile(activity, settings, modifier)
        "music" -> if (tileW > tileH * 1.4f) MusicStrip(modifier) else PanelItemView(activity, settings, PanelItem.Music, compact = true, modifier = modifier)
        else -> {
            val item: PanelItem? = when (t.key) {
                "weather" -> PanelItem.Weather
                "month" -> PanelItem.Month
                "agenda" -> PanelItem.Agenda
                "zmanim" -> PanelItem.Daily
                "photos" -> PanelItem.Photos
                else -> settings.widgets.firstOrNull { "w${it.id}" == t.key }?.let { PanelItem.Widget(it) }
            }
            if (item == null) NoteTile("This card is gone", "Remove it in edit mode.", modifier)
            else if (item is PanelItem.Widget && CrashGuard.safeMode) NoteTile("Widget paused", "Safe mode: Android widgets are off.", modifier)
            else PanelItemView(activity, settings, item, compact = true, modifier = modifier)
        }
    }
}

@Composable
private fun NoteTile(title: String, text: String, modifier: Modifier) {
    PanelCard(modifier, padding = 14.dp) {
        Text(title, color = Palette.Text, style = MaterialTheme.typography.titleSmall)
        Text(text, color = Palette.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EditOverlay(title: String, lifted: Boolean, onMoveStart: () -> Unit, onResizeStart: () -> Unit,
    onDrag: (Offset) -> Unit, onDrop: () -> Unit, onCancel: () -> Unit, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(if (expressive) 28.dp else 24.dp)
    val colors = MaterialTheme.colorScheme
    val moveStart by rememberUpdatedState(onMoveStart)
    val resizeStart by rememberUpdatedState(onResizeStart)
    val dragBy by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val cancel by rememberUpdatedState(onCancel)
    Box(Modifier.fillMaxSize().clip(shape).background(Color.Black.copy(alpha = if (lifted) 0.55f else 0.35f))
        .border(if (lifted) 3.dp else 1.5.dp, Palette.Accent.copy(alpha = if (lifted) 1f else 0.7f), shape)
        .pointerInput(Unit) { detectTapGestures { } }.pointerInput(Unit) {
            detectDragGestures(onDragStart = { moveStart() }, onDragEnd = { drop() }, onDragCancel = { cancel() }) { change, amount ->
                change.consume(); dragBy(amount)
            }
        }) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Edit, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 8.dp))
        }
        // 48 dp touch area around the 32 dp round button.
        Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onRemove() },
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(colors.errorContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, "Remove $title", tint = colors.onErrorContainer, modifier = Modifier.size(18.dp))
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).size(48.dp).pointerInput(Unit) {
            detectDragGestures(onDragStart = { resizeStart() }, onDragEnd = { drop() }, onDragCancel = { cancel() }) { change, amount ->
                change.consume(); dragBy(amount)
            }
        }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                val ink = colors.onPrimary
                Canvas(Modifier.size(16.dp)) {
                    val w = size.width
                    val sw = 2.2.dp.toPx()
                    drawLine(ink, Offset(w, w * 0.15f), Offset(w * 0.15f, w), sw, StrokeCap.Round)
                    drawLine(ink, Offset(w, w * 0.55f), Offset(w * 0.55f, w), sw, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun EditToolbar(canUndo: Boolean, onAdd: () -> Unit, onUndo: () -> Unit, onTidy: () -> Unit,
    onLayouts: () -> Unit, onCancel: () -> Unit, onDone: () -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 6.dp, shadowElevation = 12.dp) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onAdd) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Add") }
            TextButton(onClick = onUndo, enabled = canUndo) { Text("Undo") }
            TextButton(onClick = onTidy) { Text("Tidy up") }
            TextButton(onClick = onLayouts) { Text("Layouts") }
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(28.dp).background(MaterialTheme.colorScheme.outlineVariant))
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}

@Composable
private fun SheetDialog(title: String, subtitle: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.widthIn(max = 640.dp).padding(24.dp).trackTouches()) {
            Column(Modifier.padding(22.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onDismiss) { Text("Close") } }
            }
        }
    }
}

@Composable
private fun AddTileDialog(keys: List<String>, name: (String) -> String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    SheetDialog("Add a card", "It goes into the first free spot. Drag it where you want it.", onDismiss) {
        if (keys.isEmpty()) Text("Everything is already on the screen. To bind an Android widget, open Settings \u2192 Widgets.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        val ordered = keys.sortedBy { when (it) { "kasa" -> 0; "zmanim" -> 1; else -> 2 } }
        FlowRowSimple(ordered.map { k ->
            @Composable {
                val (w, h) = HomeLayout.defaultSize(k)
                val colors = MaterialTheme.colorScheme
                Surface(onClick = { onPick(k) }, shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHighest, modifier = Modifier.width(150.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Surface(shape = CircleShape, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) { Icon(tileIcon(k), null, Modifier.size(20.dp)) }
                        }
                        Text(name(k), color = colors.onSurface, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("$w \u00D7 $h", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        })
    }
}

@Composable
private fun PresetDialog(onPick: (HomeLayout.Preset) -> Unit, onDismiss: () -> Unit) {
    SheetDialog("Layouts", "Start from a ready-made layout, then adjust it. Undo brings yours back.", onDismiss) {
        HomeLayout.Preset.entries.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .clickable(role = Role.Button, onClickLabel = "Use the ${p.label} layout") { onPick(p) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PresetThumb(p, Modifier.size(width = 96.dp, height = 64.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                    Text(p.blurb, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun PresetThumb(p: HomeLayout.Preset, modifier: Modifier) {
    val sample = remember(p) { HomeLayout.preset(p, Prefs.current, listOf("weather", "month", "agenda", "zmanim")) }
    val cam = Palette.Accent
    val clock = Palette.Accent2
    val card = Palette.TextDim.copy(alpha = 0.45f)
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Bg)) {
        val cw = size.width / HomeLayout.COLS
        val rows = HomeLayout.rowsUsed(sample).coerceAtMost(HomeLayout.ROWS)
        val rh = size.height / rows
        sample.filter { it.y < rows }.forEach { t ->
            val color = when (t.key) { "camera" -> cam; "clock" -> clock; else -> card }
            drawRoundRect(color, topLeft = Offset(t.x * cw + 1.5f, t.y * rh + 1.5f),
                size = androidx.compose.ui.geometry.Size(t.w * cw - 3f, minOf(t.h, rows - t.y) * rh - 3f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f))
        }
    }
}
