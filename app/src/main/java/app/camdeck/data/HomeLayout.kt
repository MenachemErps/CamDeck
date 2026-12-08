package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/**
 * One tile on the home screen grid, in grid cells: column [x], row [y], [w] columns wide and
 * [h] rows tall. [key] is the same card key used everywhere else ("camera", "clock", "weather",
 * "month", "agenda", "zmanim", "music", "photos", or "w<widgetId>" for an Android widget).
 */
data class HomeTile(val key: String, val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h

    fun overlaps(o: HomeTile): Boolean = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun toJson(): JSONObject = JSONObject().put("k", key).put("x", x).put("y", y).put("w", w).put("h", h)

    companion object {
        fun fromJson(o: JSONObject): HomeTile? {
            val k = o.optString("k")
            if (k.isBlank()) return null
            return HomeTile(
                k,
                o.optInt("x", 0).coerceIn(0, HomeLayout.COLS - 1),
                o.optInt("y", 0).coerceIn(0, HomeLayout.MAX_ROWS - 1),
                o.optInt("w", 2).coerceIn(1, HomeLayout.COLS),
                o.optInt("h", 2).coerceIn(1, HomeLayout.MAX_ROWS),
            )
        }
    }
}

/**
 * The home screen grid: 12 columns, 8 rows fill the screen; tiles may go lower and the screen
 * then scrolls. Pure layout logic, no Compose, so it is easy to reason about:
 *
 *  - [place] puts one tile where you dropped it and pushes anything it covers straight down
 *    (like gridstack.js / Homarr), never sideways, so the rest of your layout keeps its shape.
 *  - [tidy] floats every tile up into empty space ("Tidy up" in edit mode).
 *  - [classic] builds a grid from the classic layout settings, so switching over looks familiar.
 */
object HomeLayout {
    const val COLS = 12
    const val ROWS = 8
    const val MAX_ROWS = 40

    /** Built-in tiles, in the order they are offered in "Add". */
    val BUILT_IN = listOf("camera", "clock", "weather", "month", "agenda", "zmanim", "music", "photos")

    fun title(key: String): String = when (key) {
        "camera" -> "Cameras"
        "clock" -> "Clock & Hebrew date"
        "weather" -> "Weather"
        "month" -> "Month calendar"
        "agenda" -> "Coming up"
        "zmanim" -> "Zmanim"
        "music" -> "Music player"
        "photos" -> "Photos (Immich)"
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
        else -> "\uD83E\uDDE9"
    }

    /** Smallest size (columns, rows) a tile can be resized to and still be readable. */
    fun minSize(key: String): Pair<Int, Int> = when (key) {
        "camera" -> 3 to 2
        "clock" -> 3 to 1
        "weather" -> 3 to 1
        "month" -> 3 to 3
        "music" -> 3 to 1
        else -> 2 to 2
    }

    /** Size a tile gets when you add it. */
    fun defaultSize(key: String): Pair<Int, Int> = when (key) {
        "camera" -> 8 to 6
        "clock" -> 6 to 1
        "weather" -> 4 to 3
        "month" -> 4 to 4
        "agenda" -> 4 to 3
        "zmanim" -> 3 to 3
        "music" -> 4 to 2
        "photos" -> 4 to 3
        else -> 4 to 3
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
        val each = maxOf(2, rows / cards.size)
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
            val top = if (s.clockPlacement != ClockPlacement.OFF) listOf(HomeTile("clock", 0, 0, COLS, 1)) else emptyList()
            val camY = if (top.isEmpty()) 0 else 1
            val cam = HomeTile("camera", 0, camY, COLS, ROWS - camY)
            var placed = top + cam
            cards.forEach { placed = add(placed, it) }
            return placed
        }
        val sideW = Math.round(COLS * s.panelWidthPct.coerceIn(20, 50) / 100f).coerceIn(3, 6)
        val left = s.panelSide == PanelSide.LEFT
        val camX = if (left && cards.isNotEmpty()) sideW else 0
        val camW = if (cards.isEmpty()) COLS else COLS - sideW
        val out = mutableListOf<HomeTile>()
        var camY = 0
        if (s.clockPlacement != ClockPlacement.OFF) {
            out += HomeTile("clock", camX, 0, camW, 1)
            camY = 1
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
            Preset.CAMERA_FOCUS -> listOf(HomeTile("clock", 0, 0, 9, 1), HomeTile("camera", 0, 1, 9, 7)) +
                column(cards, 9, 3, 0, ROWS)
            Preset.BALANCED -> fill(
                listOf(HomeTile("camera", 0, 0, 7, 5), HomeTile("clock", 7, 0, 5, 2)),
                listOf(
                    Triple(7, 2, 5 to 3), Triple(0, 5, 4 to 3), Triple(4, 5, 3 to 3), Triple(7, 5, 5 to 3),
                )
            )
            Preset.INFO_WALL -> fill(
                listOf(HomeTile("clock", 0, 0, 4, 2), HomeTile("camera", 4, 0, 8, 5)),
                listOf(
                    Triple(0, 2, 4 to 3), Triple(0, 5, 4 to 3), Triple(4, 5, 4 to 3), Triple(8, 5, 4 to 3),
                )
            )
            Preset.CAMERA_ONLY -> listOf(HomeTile("camera", 0, 0, COLS, ROWS))
        }
    }
}
