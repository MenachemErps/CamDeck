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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import app.camdeck.AppState
import app.camdeck.data.AppSettings
import app.camdeck.data.CameraConfig
import app.camdeck.data.ExtraPrefs
import app.camdeck.data.Extras
import app.camdeck.data.HomeLayout
import app.camdeck.data.HomeTile
import app.camdeck.data.Placement
import app.camdeck.data.ZSpot
import app.camdeck.info.DailyZmanim
import app.camdeck.info.HebrewDate
import app.camdeck.kiosk.CrashGuard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ------------------------------------------------------------------ which tiles

/** The cards the classic layout shows (side panel, then strips), in your card order. */
internal fun classicCards(s: AppSettings): List<String> =
    (panelItems(s, Placement.SIDE) + panelItems(s, Placement.TOP) + panelItems(s, Placement.BOTTOM))
        .map { it.sizeKey }.distinct()

/** The tiles on the home screen: your saved grid, or one built from the classic layout. */
internal fun homeTiles(s: AppSettings, x: Extras): List<HomeTile> {
    val valid = HomeLayout.BUILT_IN.toSet() + s.widgets.map { "w${it.id}" }
    val stored = x.homeTiles.filter { it.key in valid }
    return if (stored.isEmpty()) HomeLayout.classic(s, classicCards(s)) else stored
}

private fun tileTitle(key: String, context: android.content.Context): String {
    if (!key.startsWith("w") || key.removePrefix("w").toIntOrNull() == null) return HomeLayout.title(key)
    val id = key.removePrefix("w").toInt()
    val label = try {
        AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.loadLabel(context.packageManager)
    } catch (_: Exception) {
        null
    }
    return label?.let { "Widget: $it" } ?: "Widget #$id"
}

/** Cards with scrolling inside them, rebuilt (back to the start) when the screen is left alone. */
private val RESET_ON_IDLE = setOf("month", "agenda", "weather", "zmanim")

// ------------------------------------------------------------------ drag state

private enum class DragMode { MOVE, RESIZE }

/** What the finger is doing in edit mode. Plain fields + snapshot state, read fresh by every gesture. */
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

    /** Where the tile would land if the finger lifted now. */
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

// ------------------------------------------------------------------ the home screen

/**
 * The home screen: every card is a tile on a 24 × 16 grid. Tap ✎ (bottom corner) or press and
 * hold an empty spot to edit: drag a tile to move it, drag its corner to resize it, ✕ removes it,
 * + adds one. Tiles you drop on push the others down, like a phone's home screen.
 * Changes are saved only with Done (or automatically when the screen is left alone).
 *
 * Scrolling: the camera's column (camera, the clock above it, zmanim under it) stays put. The
 * cards beside the camera scroll on their own, and every column slides back to the top after
 * the screen has been left alone for a while.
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
    val saved = homeTiles(settings, x)

    var editing by remember { mutableStateOf(false) }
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
        draft.value = saved
        undo.clear()
        editing = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun requestEdit() {
        if (settings.pin.isBlank()) startEditing() else askPin = true
    }

    fun commit(next: List<HomeTile>) {
        if (next == draft.value) return
        undo.add(draft.value)
        if (undo.size > 30) undo.removeAt(0)
        draft.value = next
    }

    fun save() {
        ExtraPrefs.update { it.copy(homeTiles = draft.value) }
        editing = false
        drag.reset()
    }

    if (editing) {
        // A wall display must never be left stuck in edit mode: save and leave when untouched.
        ReturnWhenIdle(if (settings.homeReturnSec > 0) settings.homeReturnSec else 600, minSeconds = 120) { save() }
    }
    if (askPin) {
        ReturnWhenIdle(60) { askPin = false }
        PinDialog(expected = settings.pin, onSuccess = { askPin = false; startEditing() }, onDismiss = { askPin = false })
    }

    // Bumped once each time the screen is left alone: the calendar, events, weather and zmanim
    // cards are rebuilt, so whatever was scrolled inside them (month grid, holiday list, hours,
    // days) and a month you paged to go back to the start.
    var idleEpoch by remember { mutableIntStateOf(0) }

    // Back to the top: when edit mode closes, and whenever the screen has been left alone.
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
                if (!reset) {
                    reset = true
                    idleEpoch++
                }
            } else {
                reset = false
            }
        }
    }

    val tiles = if (editing) draft.value else saved
    val target = if (editing) drag.target() else null
    val shown = if (target != null) HomeLayout.place(tiles, target) else tiles

    // A small tick each time the tile snaps to a new cell, like a launcher.
    LaunchedEffect(target?.x, target?.y, target?.w, target?.h) {
        if (target != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    BoxWithConstraints(modifier.fillMaxSize().homeBackdrop()) {
        val pad = 8.dp
        val gap = 8.dp
        val colW = (maxWidth - pad * 2 - gap * (HomeLayout.COLS - 1)) / HomeLayout.COLS
        val rowH = (maxHeight - pad * 2 - gap * (HomeLayout.ROWS - 1)) / HomeLayout.ROWS
        val screenH = maxHeight
        drag.stepX = with(density) { (colW + gap).toPx() }
        drag.stepY = with(density) { (rowH + gap).toPx() }

        fun px(col: Int): Dp = pad + (colW + gap) * col
        fun py(row: Int): Dp = pad + (rowH + gap) * row
        fun pw(cols: Int): Dp = colW * cols + gap * (cols - 1)
        fun ph(rs: Int): Dp = rowH * rs + gap * (rs - 1)
        fun canvasH(rows: Int): Dp = pad * 2 + rowH * rows + gap * (rows - 1)

        // While editing everything is one scrolling sheet, so tiles can be dragged anywhere.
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
            Box(
                Modifier
                    .zIndex(if (dragging) 2f else 0f)
                    .offset(ax, ay)
                    .size(pw(t.w), ph(t.h))
            ) {
                key(if (t.key in RESET_ON_IDLE) idleEpoch else 0) {
                    TileContent(
                        t, activity, settings, cams, focusedId, onFocus,
                        updateReady, setupIncomplete, onOpenSettings, pw(t.w), ph(t.h),
                        Modifier.fillMaxSize()
                    )
                }
                if (editing) {
                    EditOverlay(
                        title = tileTitle(t.key, context),
                        lifted = dragging,
                        onMoveStart = {
                            drag.start = draft.value.firstOrNull { it.key == t.key }
                            drag.mode = DragMode.MOVE
                            drag.dx = 0f
                            drag.dy = 0f
                            drag.key = t.key
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onResizeStart = {
                            drag.start = draft.value.firstOrNull { it.key == t.key }
                            drag.mode = DragMode.RESIZE
                            drag.dx = 0f
                            drag.dy = 0f
                            drag.key = t.key
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                        onDrag = { d ->
                            drag.dx += d.x
                            drag.dy += d.y
                            AppState.touch()
                        },
                        onDrop = {
                            drag.target()?.let { commit(HomeLayout.place(draft.value, it)) }
                            drag.reset()
                        },
                        onCancel = { drag.reset() },
                        onRemove = {
                            // Removing the Zmanim card keeps its zmanim on screen, next to the time.
                            if (t.key == "zmanim") zmanimTo(ZSpot.CLOCK, onlyFrom = ZSpot.CARD)
                            commit(draft.value.filter { it.key != t.key })
                        },
                    )
                }
            }
        }

        /** The cards beside the camera, in columns [from] until [to], scrolling on their own. */
        @Composable
        fun SideColumn(list: List<HomeTile>, fixed: List<HomeTile>, from: Int, to: Int, state: ScrollState) {
            if (list.isEmpty() || to <= from) return
            // A fixed tile reaching over these columns above the cards (a wide clock) keeps its spot:
            // the scrolling part starts under it.
            val firstY = list.minOf { it.y }
            val topRow = fixed.filter { it.x < to && from < it.right && it.bottom <= firstY }.maxOfOrNull { it.bottom } ?: 0
            val originX = px(from) - pad
            val originY = if (topRow == 0) 0.dp else py(topRow) - pad
            val lastRow = list.maxOf { it.bottom }
            val contentH = py(lastRow) - gap + pad - originY
            Box(
                Modifier
                    .offset(originX, originY)
                    .width(pw(to - from) + pad * 2)
                    .height(screenH - originY)
            ) {
                Box(Modifier.fillMaxSize().verticalScroll(state)) {
                    Box(Modifier.fillMaxWidth().height(contentH).then(longPress)) {
                        list.forEach { t -> key(t.key) { Tile(t, originX, originY) } }
                    }
                }
                // Soft fades show there is more above / below.
                if (state.value > 0) {
                    Box(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(18.dp)
                            .background(Brush.verticalGradient(listOf(Palette.Bg.copy(alpha = 0.8f), Color.Transparent)))
                    )
                }
                if (state.value < state.maxValue) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Bg.copy(alpha = 0.85f))))
                    )
                }
            }
        }

        // The camera's column. Same place in and out of edit mode, so the cameras never restart
        // when you edit. It only scrolls while editing (or if a tile in it hangs off the screen).
        Box(Modifier.fillMaxSize().verticalScroll(fixedScroll, enabled = fixedScrolls)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(maxOf(canvasH(fixedRows), if (fixedScrolls) 0.dp else screenH))
                    .then(if (editing) Modifier.gridDots(pad, colW, rowH, gap, fixedRows) else Modifier)
                    .then(longPress)
            ) {
                // Where the dragged tile will land.
                if (target != null) {
                    Box(
                        Modifier
                            .offset(px(target.x), py(target.y))
                            .size(pw(target.w), ph(target.h))
                            .clip(RoundedCornerShape(24.dp))
                            .background(Palette.Accent.copy(alpha = 0.12f))
                            .drawBehind {
                                drawRoundRect(
                                    color = Palette.Accent,
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(24.dp.toPx()),
                                    style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f)))
                                )
                            }
                    )
                }

                fixedTiles.forEach { t -> key(t.key) { Tile(t, 0.dp, 0.dp) } }

                // The tile under the finger, following it smoothly while the real one snaps.
                val st = drag.start
                if (editing && st != null && drag.key != null) {
                    val gx = px(st.x) + with(density) { if (drag.mode == DragMode.MOVE) drag.dx.toDp() else 0.dp }
                    val gy = py(st.y) + with(density) { if (drag.mode == DragMode.MOVE) drag.dy.toDp() else 0.dp }
                    val gw = pw(st.w) + with(density) { if (drag.mode == DragMode.RESIZE) drag.dx.toDp() else 0.dp }
                    val gh = ph(st.h) + with(density) { if (drag.mode == DragMode.RESIZE) drag.dy.toDp() else 0.dp }
                    Box(
                        Modifier
                            .zIndex(3f)
                            .offset(gx, gy)
                            .size(gw.coerceAtLeast(colW), gh.coerceAtLeast(rowH))
                            .border(2.dp, Palette.Accent, RoundedCornerShape(24.dp))
                            .background(Palette.Accent.copy(alpha = 0.10f), RoundedCornerShape(24.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val tt = drag.target()
                        if (tt != null) {
                            Text(
                                "${tt.w} \u00D7 ${tt.h}", color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.background(Palette.Surface.copy(alpha = 0.85f), RoundedCornerShape(50))
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // The cards beside the camera.
        if (regions != null) {
            SideColumn(regions.left, regions.fixed, 0, regions.endLeft, leftScroll)
            SideColumn(regions.right, regions.fixed, regions.startRight, HomeLayout.COLS, rightScroll)
        }

        // No clock tile: keep a way into Settings.
        if (!editing && shown.none { it.key == "clock" }) {
            GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).padding(4.dp).alpha(0.5f))
        }

        // Edit button: a small, faint dot tucked into the rounded-off corner of the last tile, so
        // it no longer sits on top of the calendar. Press and hold any empty spot works too.
        if (!editing) {
            Surface(
                onClick = { requestEdit() },
                shape = CircleShape,
                color = Palette.Surface.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).size(30.dp).alpha(0.35f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit home screen", tint = Palette.TextDim, modifier = Modifier.size(14.dp))
                }
            }
        }

        AnimatedVisibility(
            visible = editing,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).zIndex(5f)
        ) {
            EditToolbar(
                canUndo = undo.isNotEmpty(),
                onAdd = { showAdd = true },
                onUndo = { if (undo.isNotEmpty()) draft.value = undo.removeAt(undo.lastIndex) },
                onTidy = { commit(HomeLayout.tidy(draft.value)) },
                onLayouts = { showPresets = true },
                onCancel = { editing = false; drag.reset() },
                onDone = { save() },
            )
        }
    }

    if (showAdd) {
        val available = (HomeLayout.BUILT_IN + settings.widgets.map { "w${it.id}" }).filter { k -> draft.value.none { it.key == k } }
        AddTileDialog(available, { k -> tileTitle(k, context) }, onPick = { k ->
            // Adding the Zmanim card moves your zmanim into it, so it isn't empty and nothing
            // shows twice. (Settings -> Zmanim can still put single ones elsewhere.)
            if (k == "zmanim") zmanimTo(ZSpot.CARD)
            commit(HomeLayout.add(draft.value, k))
            showAdd = false
        }, onDismiss = { showAdd = false })
    }
    if (showPresets) {
        PresetDialog(onPick = { p ->
            val cards = draft.value.map { it.key }.filter { it != "camera" && it != "clock" }.ifEmpty { classicCards(settings) }
            commit(HomeLayout.preset(p, settings, cards))
            showPresets = false
        }, onDismiss = { showPresets = false })
    }
}

/**
 * Moves the chosen zmanim to [spot] (all of them, or only those now in [onlyFrom]). Used when the
 * Zmanim card is added or removed on the home screen, so the card is never empty and the zmanim
 * never disappear.
 */
private fun zmanimTo(spot: ZSpot, onlyFrom: ZSpot? = null) {
    app.camdeck.data.Prefs.update { st ->
        val base = st.zFields.ifEmpty { app.camdeck.data.DEFAULT_ZFIELDS }
        st.copy(
            zFields = base.map { f -> if (onlyFrom == null || f.spot == onlyFrom) f.copy(spot = spot) else f },
            zPlacement = if (spot == ZSpot.CARD && st.zPlacement == Placement.OFF) Placement.SIDE else st.zPlacement
        )
    }
}

/** Soft colour glow behind the tiles, from the wallpaper colours on Android 12+. */
private fun Modifier.homeBackdrop(): Modifier = this
    .background(Palette.Bg)
    .drawBehind {
        drawRect(
            Brush.radialGradient(
                listOf(Palette.Accent.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(size.width * 0.08f, size.height * 0.0f),
                radius = size.maxDimension * 0.7f
            )
        )
        drawRect(
            Brush.radialGradient(
                listOf(Palette.Accent2.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(size.width * 0.95f, size.height * 1.0f),
                radius = size.maxDimension * 0.6f
            )
        )
    }

/** Dots at the grid corners while editing, so you can see where tiles will snap. */
private fun Modifier.gridDots(pad: Dp, colW: Dp, rowH: Dp, gap: Dp, rows: Int): Modifier = this.drawBehind {
    val p = pad.toPx()
    val sx = (colW + gap).toPx()
    val sy = (rowH + gap).toPx()
    val c = Palette.TextDim.copy(alpha = 0.3f)
    for (r in 0..rows) {
        for (col in 0..HomeLayout.COLS) {
            drawCircle(c, radius = 1.6.dp.toPx(), center = Offset(p + col * sx - gap.toPx() / 2, p + r * sy - gap.toPx() / 2))
        }
    }
}

// ------------------------------------------------------------------ tile contents

@Composable
private fun TileContent(
    t: HomeTile,
    activity: MainActivity,
    settings: AppSettings,
    cams: List<CameraConfig>,
    focusedId: String?,
    onFocus: (String?) -> Unit,
    updateReady: Boolean,
    setupIncomplete: Boolean,
    onOpenSettings: () -> Unit,
    tileW: Dp,
    tileH: Dp,
    modifier: Modifier,
) {
    when (t.key) {
        "camera" -> Box(modifier) {
            CameraArea(cams, focusedId, onFocus, settings, t.w >= t.h, onOpenSettings, Modifier.fillMaxSize())
            ZmanimUnderFeed(settings, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp), overlay = true)
        }
        // A tall, not-too-wide tile gets the big clock; otherwise the clock bar, with every font
        // sized from the tile (see ClockTileBar), so nothing is cut off or left floating.
        "clock" -> if (tileH >= 150.dp && tileW < tileH * 2.6f) {
            BigClockTile(settings, updateReady, setupIncomplete, onOpenSettings, modifier)
        } else {
            ClockTileBar(settings, updateReady, setupIncomplete, onOpenSettings, modifier)
        }
        // Your PIN-locked shortcut into the Kasa / Tapo apps.
        "kasa" -> KasaTile(activity, settings, modifier)
        // A tile wider than it is tall gets the one-row player bar (album art with the controls
        // beside it, more shown as it gets wider); a squarer or taller one keeps the regular card.
        "music" -> if (tileW > tileH * 1.4f) {
            MusicStrip(modifier)
        } else {
            PanelItemView(activity, settings, PanelItem.Music, compact = true, modifier = modifier)
        }
        else -> {
            val item: PanelItem? = when (t.key) {
                "weather" -> PanelItem.Weather
                "month" -> PanelItem.Month
                "agenda" -> PanelItem.Agenda
                "zmanim" -> PanelItem.Daily
                "photos" -> PanelItem.Photos
                else -> settings.widgets.firstOrNull { "w${it.id}" == t.key }?.let { PanelItem.Widget(it) }
            }
            if (item == null) {
                NoteTile("This card is gone", "Remove it in edit mode.", modifier)
            } else if (item is PanelItem.Widget && CrashGuard.safeMode) {
                NoteTile("Widget paused", "Safe mode: Android widgets are off.", modifier)
            } else {
                PanelItemView(activity, settings, item, compact = true, modifier = modifier)
            }
        }
    }
}

@Composable
private fun NoteTile(title: String, text: String, modifier: Modifier) {
    PanelCard(modifier, padding = 14.dp) {
        Text(title, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = Palette.TextDim, fontSize = 13.sp)
    }
}

/**
 * A big, glanceable clock for a tall clock tile: the time sized to the tile, the date, the
 * Hebrew date (rolling over at shkiah / tzeis like the clock bar) and any zmanim you put
 * "next to the time".
 */
@Composable
private fun BigClockTile(s: AppSettings, updateReady: Boolean, setupIncomplete: Boolean, onOpenSettings: () -> Unit, modifier: Modifier) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000 - (value % 1000))
        }
    }
    val zst by DailyZmanim.state.collectAsState()
    val minute = now / 60_000
    val rolled = remember(minute, zst, s.hebChange) { hebRolled(s, DailyZmanim.current(zst)) }
    val hebDate = remember(minute, rolled, s.hebrewDateHebrew, s.hebNightLabel) {
        HebrewDate.clockText(now, rolled, s.hebrewDateHebrew, s.hebNightLabel)
    }
    val date = Date(now)
    val pattern = when {
        s.use24h && s.showSeconds -> "HH:mm:ss"
        s.use24h -> "HH:mm"
        s.showSeconds -> "h:mm:ss"
        else -> "h:mm"
    }
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Palette.CardHi, Palette.Card)))
            .border(1.dp, Palette.Stroke.copy(alpha = 0.6f), shape)
    ) {
        val density = LocalDensity.current
        val hasZmanim = s.zFields.any { it.spot == ZSpot.CLOCK }
        val bigDp = minOf(maxHeight * (if (hasZmanim) 0.34f else 0.42f), maxWidth * (if (s.showSeconds) 0.15f else 0.2f))
        val big = with(density) { bigDp.toSp() }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    SimpleDateFormat(pattern, Locale.getDefault()).format(date),
                    color = Palette.Text, fontSize = big, lineHeight = big, fontWeight = FontWeight.Light,
                    maxLines = 1, softWrap = false
                )
                if (!s.use24h) {
                    Text(
                        SimpleDateFormat("a", Locale.US).format(date).lowercase(),
                        color = Palette.TextDim, fontSize = 18.sp, maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
                    )
                }
            }
            Text(
                SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(date),
                color = Palette.TextDim, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (s.showHebrewDate) {
                Text(
                    hebDate, color = Palette.Accent, fontSize = 22.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (hasZmanim) {
                Spacer(Modifier.height(8.dp))
                ZmanimClockItems(s, Modifier.fillMaxWidth())
            }
        }
        GearButton(setupIncomplete, onOpenSettings, Modifier.align(Alignment.TopEnd).alpha(0.7f))
        if (updateReady) {
            Text(
                "Update", color = Palette.OnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Good)
                    .clickable { onOpenSettings() }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ edit mode pieces

/**
 * Covers a tile while editing: blocks taps on the card underneath, shows its name, and has the
 * move area (the whole tile), the ✕ and the resize corner.
 */
@Composable
private fun EditOverlay(
    title: String,
    lifted: Boolean,
    onMoveStart: () -> Unit,
    onResizeStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDrop: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Color.Black.copy(alpha = if (lifted) 0.55f else 0.35f))
            .border(if (lifted) 3.dp else 1.5.dp, Palette.Accent.copy(alpha = if (lifted) 1f else 0.7f), shape)
            .pointerInput(Unit) { detectTapGestures { } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { onMoveStart() },
                    onDragEnd = { onDrop() },
                    onDragCancel = { onCancel() },
                ) { change, amount ->
                    change.consume()
                    onDrag(amount)
                }
            }
    ) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("\u2725", color = Color.White, fontSize = 22.sp)
            Text(
                title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 8.dp)
            )
        }
        // Remove.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(32.dp)
                .clip(CircleShape)
                .background(Palette.Bad)
                .clickable { onRemove() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Remove $title", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        // Resize corner: a big touch target with a drawn grip.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(48.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { onResizeStart() },
                        onDragEnd = { onDrop() },
                        onDragCancel = { onCancel() },
                    ) { change, amount ->
                        change.consume()
                        onDrag(amount)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Palette.Accent), contentAlignment = Alignment.Center) {
                val ink = Palette.OnAccent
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
private fun EditToolbar(
    canUndo: Boolean,
    onAdd: () -> Unit,
    onUndo: () -> Unit,
    onTidy: () -> Unit,
    onLayouts: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TextButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
            TextButton(onClick = onUndo, enabled = canUndo) { Text("\u21B6 Undo") }
            TextButton(onClick = onTidy) { Text("\u2B06 Tidy up") }
            TextButton(onClick = onLayouts) { Text("\u25A6 Layouts") }
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(28.dp).background(MaterialTheme.colorScheme.outlineVariant))
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}

@Composable
private fun SheetDialog(title: String, subtitle: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.widthIn(max = 640.dp).padding(24.dp).trackTouches()
        ) {
            Column(Modifier.padding(22.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Column(Modifier.verticalScroll(rememberScrollState())) { content() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun AddTileDialog(keys: List<String>, name: (String) -> String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    SheetDialog("Add a card", "It goes into the first free spot. Drag it where you want it.", onDismiss) {
        if (keys.isEmpty()) {
            Text(
                "Everything is already on the screen. To add an Android widget: Settings \u2192 Widgets.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp
            )
        }
        // Shortcuts and the Zmanim card first, so they're never hidden at the bottom of the list.
        val ordered = keys.sortedBy { when (it) { "kasa" -> 0; "zmanim" -> 1; else -> 2 } }
        FlowRowSimple(ordered.map { k ->
            @Composable {
                val (w, h) = HomeLayout.defaultSize(k)
                Column(
                    Modifier
                        .width(150.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable { onPick(k) }
                        .padding(14.dp)
                ) {
                    Text(HomeLayout.icon(k), fontSize = 30.sp)
                    Text(
                        name(k), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Text("$w \u00D7 $h", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        })
    }
}

@Composable
private fun PresetDialog(onPick: (HomeLayout.Preset) -> Unit, onDismiss: () -> Unit) {
    SheetDialog("Layouts", "Start from a ready-made layout, then adjust it. Undo brings yours back.", onDismiss) {
        HomeLayout.Preset.entries.forEach { p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onPick(p) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PresetThumb(p, Modifier.size(width = 96.dp, height = 64.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(p.blurb, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
        }
    }
}

/** A tiny picture of a preset, drawn from the same tiles it would make (sample cards). */
@Composable
private fun PresetThumb(p: HomeLayout.Preset, modifier: Modifier) {
    val sample = remember(p) {
        val s = app.camdeck.data.Prefs.current
        HomeLayout.preset(p, s, listOf("weather", "month", "agenda", "zmanim"))
    }
    val cam = Palette.Accent
    val clock = Palette.Accent2
    val card = Palette.TextDim.copy(alpha = 0.45f)
    val bg = Palette.Bg
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(bg)) {
        val cw = size.width / HomeLayout.COLS
        val rows = HomeLayout.rowsUsed(sample).coerceAtMost(HomeLayout.ROWS)
        val rh = size.height / rows
        sample.filter { it.y < rows }.forEach { t ->
            val color = when (t.key) {
                "camera" -> cam
                "clock" -> clock
                else -> card
            }
            drawRoundRect(
                color,
                topLeft = Offset(t.x * cw + 1.5f, t.y * rh + 1.5f),
                size = androidx.compose.ui.geometry.Size(t.w * cw - 3f, minOf(t.h, rows - t.y) * rh - 3f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f)
            )
        }
    }
}
