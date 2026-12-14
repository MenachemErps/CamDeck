package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** A tile in home-screen grid cells. Widget keys are w<widgetId>. */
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
            val factor = if (o.optInt("g", 1) >= HomeLayout.GRID_VERSION) 1 else 2
            fun cell(name: String, fallback: Int): Int =
                (o.optInt(name, fallback).toLong() * factor).coerceIn(0L, HomeLayout.MAX_ROWS.toLong()).toInt()
            return HomeLayout.clamp(HomeTile(k, cell("x", 0), cell("y", 0), cell("w", 2), cell("h", 2)))
        }
    }
}

/** The home screen grid. All mutations and storage use the same bounds. */
object HomeLayout {
    const val COLS = 24
    const val ROWS = 16
    // Older versions could push cards beyond row 80. Keep space to recover those layouts.
    const val MAX_ROWS = 512
    private const val MAX_TILE_HEIGHT = 80
    const val GRID_VERSION = 2

    // Zemer is not a tile: it lives in the music player (its approved artists in the Library, the rest in the PIN-protected Zemer tab).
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
        val w = t.w.coerceIn(mw, COLS)
        val h = t.h.coerceIn(mh, MAX_TILE_HEIGHT)
        return t.copy(x = t.x.coerceIn(0, COLS - w), y = t.y.coerceIn(0, MAX_ROWS - h), w = w, h = h)
    }

    private val byPosition = compareBy<HomeTile>({ it.y }, { it.x })

    /** Keep the column and jump past blockers. Every jump strictly increases y. */
    private fun pushDown(tile: HomeTile, placed: List<HomeTile>): HomeTile? {
        var candidate = tile
        while (candidate.bottom <= MAX_ROWS) {
            val next = placed.filter { it.overlaps(candidate) }.maxOfOrNull { it.bottom } ?: return candidate
            candidate = candidate.copy(y = next)
        }
        return null
    }

    /** Reject the entire move if it would push a neighbor outside the saved grid. */
    fun place(tiles: List<HomeTile>, moved: HomeTile): List<HomeTile> {
        val m = clamp(moved)
        val placed = mutableListOf(m)
        for (t in tiles.filter { it.key != m.key }.sortedWith(byPosition)) {
            placed += pushDown(clamp(t), placed) ?: return tiles
        }
        return placed
    }

    fun tidy(tiles: List<HomeTile>): List<HomeTile> {
        val out = mutableListOf<HomeTile>()
        for (t in tiles.sortedWith(byPosition)) {
            out += pushDown(clamp(t).copy(y = 0), out) ?: return tiles
        }
        return out
    }

    /** First empty spot, including the last legal starting row. */
    fun firstFree(tiles: List<HomeTile>, key: String, w: Int, h: Int): HomeTile? {
        val size = clamp(HomeTile(key, 0, 0, w, h))
        for (y in 0..MAX_ROWS - size.h) {
            for (x in 0..COLS - size.w) {
                val c = size.copy(x = x, y = y)
                if (tiles.none { it.overlaps(c) }) return c
            }
        }
        return null
    }

    fun add(tiles: List<HomeTile>, key: String): List<HomeTile> {
        if (tiles.any { it.key == key }) return tiles
        val (w, h) = defaultSize(key)
        return firstFree(tiles, key, w, h)?.let { tiles + it } ?: tiles
    }

    fun rowsUsed(tiles: List<HomeTile>): Int = max(ROWS, tiles.maxOfOrNull { it.bottom } ?: 0)

    data class Regions(
        val fixed: List<HomeTile>,
        val left: List<HomeTile>,
        val right: List<HomeTile>,
        val endLeft: Int,
        val startRight: Int,
    ) {
        val fixedOverflows: Boolean get() = (fixed.maxOfOrNull { it.bottom } ?: 0) > ROWS
    }

    fun regions(tiles: List<HomeTile>): Regions? {
        val cam = tiles.firstOrNull { it.key == "camera" } ?: return null
        val fixed = tiles.filter { it.x < cam.right && cam.x < it.right }
        val left = tiles.filter { it.right <= cam.x }
        val right = tiles.filter { it.x >= cam.right }
        return Regions(fixed, left, right, cam.x, cam.right)
    }

    fun toJson(tiles: List<HomeTile>): JSONArray = JSONArray().also { a -> tiles.forEach { a.put(it.toJson()) } }

    fun fromJson(a: JSONArray?): List<HomeTile> {
        if (a == null) return emptyList()
        val decoded = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { HomeTile.fromJson(it) } }
            .distinctBy { it.key }
        val placed = mutableListOf<HomeTile>()
        for (tile in decoded) {
            // Valid saved layouts keep their exact positions and order. Only repair collisions.
            val recovered = pushDown(tile, placed) ?: firstFree(placed, tile.key, tile.w, tile.h)
            if (recovered != null) placed += recovered
        }
        return placed
    }

    private fun column(cards: List<String>, x: Int, w: Int, top: Int, rows: Int): List<HomeTile> {
        if (cards.isEmpty()) return emptyList()
        val each = maxOf(4, rows / cards.size)
        var y = top
        return cards.mapNotNull { k ->
            val h = maxOf(if (k == cards.last() && y + each < top + rows) top + rows - y else each, minSize(k).second)
            if (y + h > MAX_ROWS) null else HomeTile(k, x, y, w, h).also { y += h }
        }
    }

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

    /**
     * The home screen a new install starts with: the owner's own screen (Dec 14). The clock and its events across the top of the left two
     * thirds, the camera under it, the music player and the Zmanim card side by side along the bottom, and on the right the weather above the
     * month calendar. The six tiles fill the 24 x 16 grid exactly. The Zmanim card shows the four times chosen for it by [STARTER_ZFIELDS].
     * Used only when nothing has been saved yet and no camera has been added (see [ExtraPrefs]); a tablet that already has a layout keeps it.
     */
    fun starter(): List<HomeTile> = listOf(
        HomeTile("clock", 0, 0, 16, 3),
        HomeTile("camera", 0, 3, 16, 10),
        HomeTile("music", 0, 13, 8, 3),
        HomeTile("zmanim", 8, 13, 8, 3),
        HomeTile("weather", 16, 0, 8, 8),
        HomeTile("month", 16, 8, 8, 8),
    )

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
                listOf(Triple(14, 4, 10 to 6), Triple(0, 10, 8 to 6), Triple(8, 10, 6 to 6), Triple(14, 10, 10 to 6)),
            )
            Preset.INFO_WALL -> fill(
                listOf(HomeTile("clock", 0, 0, 8, 4), HomeTile("camera", 8, 0, 16, 10)),
                listOf(Triple(0, 4, 8 to 6), Triple(0, 10, 8 to 6), Triple(8, 10, 8 to 6), Triple(16, 10, 8 to 6)),
            )
            Preset.CAMERA_ONLY -> listOf(HomeTile("camera", 0, 0, COLS, ROWS))
        }
    }
}
