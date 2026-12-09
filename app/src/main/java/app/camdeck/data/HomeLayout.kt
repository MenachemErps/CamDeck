package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/**
 * One tile on the home screen grid, in grid cells: column [x], row [y], [w] columns wide and
 * [h] rows tall. [key] is the same card key used everywhere else ("camera", "clock", "weather",
 * "month", "agenda", "zmanim", "music", "photos", "kasa", or "w<widgetId>" for an Android widget).
 */
data class HomeTile(val key: String, val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h

    fun overlaps(o: HomeTile): Boolean = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun toJson(): JSONObject = JSONObject().put("k", key).put("x", x).put("y", y).put("w", w).put("h", h)
        .put("g", HomeLayout.GRID_VERSION)

    companion object {
        fun fromJson(o: JSONObject): HomeTile? {
            val k = o.optString("k")
            if (k.isBlank()) return null
            // Layouts saved on the old 12 × 8 grid (no "g") are doubled onto the finer 24 × 16 grid,
            // so they look exactly the same after the update.
            val f = if (o.optInt("g", 1) >= HomeLayout.GRID_VERSION) 1 else 2
            return HomeTile(
                k,
                (o.optInt("x", 0) * f).coerceIn(0, HomeLayout.COLS - 1),
                (o.optInt("y", 0) * f).coerceIn(0, HomeLayout.MAX_ROWS - 1),
                (o.optInt("w", 2) * f).coerceIn(1, HomeLayout.COLS),
                (o.optInt("h", 2) * f).coerceIn(1, HomeLayout.MAX_ROWS),
            )
        }
    }
}

/**
 * The home screen grid: 24 columns, 16 rows fill the screen; tiles may go lower and the side
 * columns then scroll. Pure layout logic, no Compose, so it is easy to reason about:
 *
 *  - [place] puts one tile where you dropped it and pushes anything it covers straight down
 *    (like gridstack.js / Homarr), never sideways, so the rest of your layout keeps its shape.
 *  - [tidy] floats every tile up into empty space ("Tidy up" in edit mode).
 *  - [classic] builds a grid from the classic layout settings, so switching over looks familiar.
 *  - [regions] splits the grid into the camera column (never scrolls) and the side columns
 *    (scroll on their own).
 */
object HomeLayout {
    const val COLS = 24
    const val ROWS = 16
    const val MAX_ROWS = 80

    /** 2 = the 24 × 16 grid. Tiles saved without it are from the old 12 × 8 grid. */
    const val GRID_VERSION = 2

    /** Built-in tiles, in the order they are offered in "Add". */
    val BUILT_IN = listOf("camera", "clock", "weather", "month", "agenda", "zmanim", "music", "photos", "kasa")

    fun title(key: String): String = when (key) {
        "camera" -> "Cameras"
        "clock" -> "Clock & Hebrew date"
        "weather" -> "Weather"
        "month" -> "Month calendar"
        "agenda" -> "Coming up"
        "zmanim" -> "Zmanim"
        "music" -> "Music player"
        "photos" -> "Photos (Immich)"
        "kasa" -> "Set Shabbos lighting"
        else -> "Widget"
    }

    fun icon(key: String): String = when (key) {
        "camera" -> "\uD83D\uDCF9"
        "clock" -> "\uD83D\uDD52"
        "weather" -> "\u26C5"
        "month" -> "\uD83D\uDCC5"
        "agenda" -> "\uD83D\uDDD3\uFE0F"
        "zmanim" -> "\uD83D\uDD6F\uFE0F"
        "music" -> "\uD83C\uDFB5"
        "photos" -> "\uD83D\uDDBC\uFE0F"
        "kasa" -> "\uD83D\uDCA1"
        else -> "\uD83E\uDDE9"
    }

    /** Smallest size (columns, rows) a tile can be resized to and still be readable. */
    fun minSize(key: String): Pair<Int, Int> = when (key) {
        "camera" -> 5 to 3
        "clock" -> 5 to 2
        "weather" -> 5 to 2
        "month" -> 5 to 5
        "agenda" -> 4 to 3
        "zmanim" -> 3 to 2
        "music" -> 5 to 2
        "photos" -> 4 to 3
        "kasa" -> 4 to 2
        else -> 3 to 2
    }

    /** Size a tile gets when you add it. */
    fun defaultSize(key: String): Pair<Int, Int> = when (key) {
        "camera" -> 16 to 12
        "clock" -> 12 to 2
        "weather" -> 8 to 6
        "month" -> 8 to 8
        "agenda" -> 8 to 6
        "zmanim" -> 6 to 3
        "music" -> 8 to 4
        "photos" -> 8 to 6
        "kasa" -> 8 to 3
        else -> 8 to 6
    }

    fun clamp(t: HomeTile): HomeTile {
        val (mw, mh) = minSize(t.key)
        val w = t.w.coerceIn(minOf(mw, COLS), COLS)
        val h = t.h.coerceIn(mh, MAX_ROWS)
        return t.copy(x = t.x.coerceIn(0, COLS - w), y = t.y.coerceIn(0, MAX_ROWS - h), w = w, h = h)
    }

    /**
     * Puts [moved] exactly where it was dropped (or resized) and pushes every tile it now covers
     * down, top to bottom, until nothing overlaps. Other tiles never move sideways.
     */
    fun place(tiles: List<HomeTile>, moved: HomeTile): List<HomeTile> {
        val m = clamp(moved)
        val placed = mutableListOf(m)
        tiles.filter { it.key != m.key }.sortedWith(compareBy({ it.y }, { it.x })).forEach { t ->
            var c = t
            var guard = 0
            while (guard++ < MAX_ROWS * 2) {
                val hit = placed.filter { it.overlaps(c) }
                if (hit.isEmpty()) break
                c = c.copy(y = hit.maxOf { it.bottom })
            }
            placed += c
        }
        return placed
    }

    /** Floats every tile up as far as it can go, keeping columns. */
    fun tidy(tiles: List<HomeTile>): List<HomeTile> {
        val out = mutableListOf<HomeTile>()
        tiles.sortedWith(compareBy({ it.y }, { it.x })).forEach { t ->
            var c = t.copy(y = 0)
            while (out.any { it.overlaps(c) }) c = c.copy(y = c.y + 1)
            out += c
        }
        return out
    }

    /** First empty spot (top to bottom, left to right) for a w×h tile. */
    fun firstFree(tiles: List<HomeTile>, key: String, w: Int, h: Int): HomeTile {
        val ww = w.coerceIn(1, COLS)
        for (y in 0 until MAX_ROWS - h) {
            for (x in 0..COLS - ww) {
                val c = HomeTile(key, x, y, ww, h)
                if (tiles.none { it.overlaps(c) }) return c
            }
        }
        return HomeTile(key, 0, (tiles.maxOfOrNull { it.bottom } ?: 0), ww, h)
    }

    fun add(tiles: List<HomeTile>, key: String): List<HomeTile> {
        if (tiles.any { it.key == key }) return tiles
        val (w, h) = defaultSize(key)
        return tiles + firstFree(tiles, key, w, h)
    }

    /** Rows used by the tiles (at least a full screen). */
    fun rowsUsed(tiles: List<HomeTile>): Int = max(ROWS, tiles.maxOfOrNull { it.bottom } ?: 0)

    // ------------------------------------------------------------------ scrolling regions

    /**
     * The home screen split for scrolling. [fixed] = every tile that shares a column with the
     * camera (the camera itself, the clock above it, zmanim under it): these never scroll.
     * [left] / [right] = tiles fully beside the camera; each side scrolls on its own.
     * The left side is columns 0 until [endLeft], the right side [startRight] until COLS.
     */
    data class Regions(
        val fixed: List<HomeTile>,
        val left: List<HomeTile>,
        val right: List<HomeTile>,
        val endLeft: Int,
        val startRight: Int,
    ) {
        /** A tile in the camera column hangs below the screen, so that column has to scroll after all. */
        val fixedOverflows: Boolean get() = (fixed.maxOfOrNull { it.bottom } ?: 0) > ROWS
    }

    /** Null when there is no camera tile: then the whole screen scrolls as one. */
    fun regions(tiles: List<HomeTile>): Regions? {
        val cam = tiles.firstOrNull { it.key == "camera" } ?: return null
        val fixed = tiles.filter { it.x < cam.right && cam.x < it.right }
        val left = tiles.filter { it.right <= cam.x }
        val right = tiles.filter { it.x >= cam.right }
        return Regions(fixed, left, right, cam.x, cam.right)
    }

    // ------------------------------------------------------------------ storage

    fun toJson(tiles: List<HomeTile>): JSONArray = JSONArray().also { a -> tiles.forEach { a.put(it.toJson()) } }

    fun fromJson(a: JSONArray?): List<HomeTile> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { HomeTile.fromJson(it) } }
            .distinctBy { it.key }
    }

    // ------------------------------------------------------------------ starting layouts

    /** Stacks [cards] in one column, sharing [rows] rows, then continues below. */
    private fun column(cards: List<String>, x: Int, w: Int, top: Int, rows: Int): List<HomeTile> {
        if (cards.isEmpty()) return emptyList()
        val each = maxOf(4, rows / cards.size)
        var y = top
        return cards.mapIndexed { i, k ->
            val last = i == cards.lastIndex && y + each < top + rows
            val h = if (last) top + rows - y else each
            HomeTile(k, x, y, w, maxOf(h, minSize(k).second)).also { y += it.h }
        }
    }

    /**
     * The classic layout as a grid: clock above the camera, the side-panel cards stacked beside it
     * on the same side and with roughly the same width, strip cards after them.
     */
    fun classic(s: AppSettings, cards: List<String>): List<HomeTile> {
        if (s.layout == LayoutMode.FULLSCREEN) {
            val top = if (s.clockPlacement != ClockPlacement.OFF) listOf(HomeTile("clock", 0, 0, COLS, 2)) else emptyList()
            val camY = if (top.isEmpty()) 0 else 2
            val cam = HomeTile("camera", 0, camY, COLS, ROWS - camY)
            var placed = top + cam
            cards.forEach { placed = add(placed, it) }
            return placed
        }
        val sideW = Math.round(COLS * s.panelWidthPct.coerceIn(20, 50) / 100f).coerceIn(6, 12)
        val left = s.panelSide == PanelSide.LEFT
        val camX = if (left && cards.isNotEmpty()) sideW else 0
        val camW = if (cards.isEmpty()) COLS else COLS - sideW
        val out = mutableListOf<HomeTile>()
        var camY = 0
        if (s.clockPlacement != ClockPlacement.OFF) {
            out += HomeTile("clock", camX, 0, camW, 2)
            camY = 2
        }
        out += HomeTile("camera", camX, camY, camW, ROWS - camY)
        out += column(cards, if (left) 0 else camW, sideW, 0, ROWS)
        return out
    }

    /** Ready-made layouts offered in edit mode → Layouts. */
    enum class Preset(val label: String, val blurb: String) {
        CLASSIC("Classic", "Like the old screen: clock and camera, cards in a column"),
        CAMERA_FOCUS("Camera focus", "A big camera with a slim column of cards"),
        BALANCED("Balanced", "Camera top left, big clock and cards around it"),
        INFO_WALL("Info wall", "Big clock and calendar first, camera smaller"),
        CAMERA_ONLY("Camera only", "Just the cameras, edge to edge"),
    }

    fun preset(p: Preset, s: AppSettings, cards: List<String>): List<HomeTile> {
        fun fill(base: List<HomeTile>, slots: List<Triple<Int, Int, Pair<Int, Int>>>): List<HomeTile> {
            var out = base
            cards.forEachIndexed { i, k ->
                out = if (i < slots.size) {
                    val (x, y, wh) = slots[i]
                    place(out, HomeTile(k, x, y, wh.first, wh.second))
                } else add(out, k)
            }
            return out
        }
        return when (p) {
            Preset.CLASSIC -> classic(s, cards)
            Preset.CAMERA_FOCUS -> listOf(HomeTile("clock", 0, 0, 18, 2), HomeTile("camera", 0, 2, 18, 14)) +
                column(cards, 18, 6, 0, ROWS)
            Preset.BALANCED -> fill(
                listOf(HomeTile("camera", 0, 0, 14, 10), HomeTile("clock", 14, 0, 10, 4)),
                listOf(
                    Triple(14, 4, 10 to 6), Triple(0, 10, 8 to 6), Triple(8, 10, 6 to 6), Triple(14, 10, 10 to 6),
                )
            )
            Preset.INFO_WALL -> fill(
                listOf(HomeTile("clock", 0, 0, 8, 4), HomeTile("camera", 8, 0, 16, 10)),
                listOf(
                    Triple(0, 4, 8 to 6), Triple(0, 10, 8 to 6), Triple(8, 10, 8 to 6), Triple(16, 10, 8 to 6),
                )
            )
            Preset.CAMERA_ONLY -> listOf(HomeTile("camera", 0, 0, COLS, ROWS))
        }
    }
}
