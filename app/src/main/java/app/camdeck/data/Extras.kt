package app.camdeck.data

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import app.camdeck.AppState
import app.camdeck.util.EventLog
import org.json.JSONObject

enum class DeckTheme { DARK, LIGHT, SYSTEM }

enum class ExpressiveLayout(val title: String) {
    AUTO("Automatic"), COMPACT("Compact"), STANDARD("Standard");

    fun compact(widthDp: Int, heightDp: Int, fontScale: Float): Boolean = when (this) {
        COMPACT -> true
        STANDARD -> false
        AUTO -> widthDp < 1200 || heightDp < 840 || fontScale > 1.1f
    }
}

enum class DeckPreset(val title: String) {
    CURRENT("My colors"), PIXEL_DARK("Pixel Dark"), OCEAN("Ocean"), FOREST("Forest"),
    AMOLED("AMOLED"), WARM("Warm"), PIXEL_LIGHT("Pixel Light")
}

/** Newer settings, persisted together and included in automatic backups under extras. */
data class Extras(
    val musicPlacement: Placement = Placement.SIDE,
    val musicShabbosBlock: Boolean = true,
    val musicBlockBeforeMin: Int = 20,
    val musicBlockAfterMin: Int = 10,
    val zShabbosDays: Int = 7,
    /** "Shabbos ends": 0 = the zmanim source's own time; otherwise this many minutes after that day's shkiah. */
    val zMotzeiMin: Int = 0,
    val vortTestMode: Boolean = false,
    /** The fact, vort and kids' buttons drawn as Material 3 tonal buttons with one-color icons (Settings \u2192 Zmanim). Expressive also enables this look without changing the saved switch. */
    val torahM3Buttons: Boolean = false,
    val inviteDailyLimit: Int = 0,
    val inviteMonthlyLimit: Int = 0,
    /** Test: the Aa button in the invitation camera reads English cards on the tablet (ML Kit) instead of the AI. */
    val inviteMlKitTest: Boolean = false,
    val musicCacheMb: Int = 1024,
    val immichPlacement: Placement = Placement.OFF,
    val immichUrl: String = "",
    val immichRange: Int = 0,
    val immichSlideSec: Int = 10,
    val immichCardDp: Int = 240,
    /** 0 = Immich's own "on this day" memories, 1 = pictures from the same Hebrew date in earlier years. */
    val immichMode: Int = 0,
    /** Hebrew-date mode: how many Hebrew years back to look. */
    val immichHebYears: Int = 25,
    /** Hebrew-date mode: most pictures taken from any one year. */
    val immichHebPerYear: Int = 6,
    /** Photo check on the tablet (ML Kit) before pictures are shown. Off = ML Kit is never started. */
    val immichCheck: Boolean = false,
    /** How sure the check must be (percent) before it keeps a picture off. */
    val immichCheckLevel: Int = 60,
    val cardOrder: List<String> = emptyList(),
    val homeGrid: Boolean = true,
    val homeTiles: List<HomeTile> = emptyList(),
    /** A second home-screen grid shown on Shabbos and Yom Tov (see ShabbosGuard.windowNow). Off by default. */
    val shabbosLayout: Boolean = false,
    /** The Shabbos grid. Empty = not changed yet, so the weekday grid is used (and copied when first edited). */
    val shabbosTiles: List<HomeTile> = emptyList(),
    val theme: DeckTheme = DeckTheme.DARK,
    val wallpaperColors: Boolean = true,
    val textSizes: Map<String, Int> = emptyMap(),
    /** Block color per clock-tile slot (opaque ARGB). A slot that is missing uses the theme color. */
    val tintColors: Map<String, Int> = emptyMap(),
    /** Block strength per slot in percent (10..100). A slot that is missing is 100, fully solid. */
    val tintStrength: Map<String, Int> = emptyMap(),
    /**
     * Settings \u2192 Colors: a card for every part instead of one for all ([TintLayout]). When nothing is saved for it, it starts on only if what
     * is saved already differs between the parts, so nothing a person set is hidden.
     */
    val tintSeparate: Boolean = false,
    /** Settings \u2192 Text size: every area on its own instead of one size for all ([SizeLayout]); starts on the same way. */
    val textSeparate: Boolean = false,
    val expressive: Boolean = false,
    val expressiveLayout: ExpressiveLayout = ExpressiveLayout.AUTO,
    val expressivePreset: DeckPreset = DeckPreset.CURRENT,
) {
    val activePreset: DeckPreset get() = if (expressive) expressivePreset else DeckPreset.CURRENT

    fun toJson(): JSONObject = JSONObject()
        .put("musicPlacement", musicPlacement.name).put("musicShabbosBlock", musicShabbosBlock)
        .put("musicBlockBeforeMin", musicBlockBeforeMin).put("musicBlockAfterMin", musicBlockAfterMin)
        .put("zShabbosDays", zShabbosDays).put("zMotzeiMin", zMotzeiMin).put("vortTestMode", vortTestMode)
        .put("torahM3Buttons", torahM3Buttons)
        .put("inviteDailyLimit", inviteDailyLimit).put("inviteMonthlyLimit", inviteMonthlyLimit)
        .put("inviteMlKitTest", inviteMlKitTest)
        .put("musicCacheMb", musicCacheMb)
        .put("immichPlacement", immichPlacement.name).put("immichUrl", immichUrl)
        .put("immichRange", immichRange).put("immichSlideSec", immichSlideSec).put("immichCardDp", immichCardDp)
        .put("immichMode", immichMode).put("immichHebYears", immichHebYears).put("immichHebPerYear", immichHebPerYear)
        .put("immichCheck", immichCheck).put("immichCheckLevel", immichCheckLevel)
        .put("cardOrder", org.json.JSONArray(cardOrder))
        .put("homeGrid", homeGrid)
        .put("homeTiles", HomeLayout.toJson(homeTiles))
        .put("shabbosLayout", shabbosLayout)
        .put("shabbosTiles", HomeLayout.toJson(shabbosTiles))
        .put("expressive", expressive)
        .put("expressiveLayout", expressiveLayout.name)
        .put("expressivePreset", expressivePreset.name)
        .put("theme", theme.name)
        .put("wallpaperColors", wallpaperColors)
        .put("textSizes", JSONObject(textSizes))
        .put("tintColors", JSONObject(tintColors))
        .put("tintStrength", JSONObject(tintStrength))
        .put("tintSeparate", tintSeparate)
        .put("textSeparate", textSeparate)

    companion object {
        fun fromJson(o: JSONObject): Extras {
            val d = Extras()
            val sizes = o.optJSONObject("textSizes")?.let { values ->
                values.keys().asSequence().mapNotNull { key ->
                    values.optInt(key, 100).takeIf { it in setOf(90, 110, 120) }?.let { key to it }
                }.toMap()
            }.orEmpty()
            val tints = o.optJSONObject("tintColors")?.let { values ->
                values.keys().asSequence().mapNotNull { key ->
                    values.optInt(key, 0).takeIf { it != 0 }?.let { key to it }
                }.toMap()
            }.orEmpty()
            val strengths = o.optJSONObject("tintStrength")?.let { values ->
                values.keys().asSequence().map { key -> key to values.optInt(key, 100).coerceIn(10, 100) }.toMap()
            }.orEmpty()
            return Extras(
                musicPlacement = enumOr(o.optString("musicPlacement"), d.musicPlacement),
                musicShabbosBlock = o.optBoolean("musicShabbosBlock", d.musicShabbosBlock),
                // Never negative: a negative margin would start the music lock after candle lighting or end it before havdalah.
                // Settings offers 0 to 60; the upper bound here is only a sanity limit.
                musicBlockBeforeMin = o.optInt("musicBlockBeforeMin", d.musicBlockBeforeMin).coerceIn(0, 180),
                musicBlockAfterMin = o.optInt("musicBlockAfterMin", d.musicBlockAfterMin).coerceIn(0, 180),
                zShabbosDays = o.optInt("zShabbosDays", d.zShabbosDays),
                zMotzeiMin = o.optInt("zMotzeiMin", d.zMotzeiMin).coerceIn(0, 90),
                vortTestMode = o.optBoolean("vortTestMode", d.vortTestMode),
                torahM3Buttons = o.optBoolean("torahM3Buttons", d.torahM3Buttons),
                inviteDailyLimit = o.optInt("inviteDailyLimit", d.inviteDailyLimit).coerceAtLeast(0),
                inviteMonthlyLimit = o.optInt("inviteMonthlyLimit", d.inviteMonthlyLimit).coerceAtLeast(0),
                inviteMlKitTest = o.optBoolean("inviteMlKitTest", d.inviteMlKitTest),
                musicCacheMb = o.optInt("musicCacheMb", d.musicCacheMb).coerceIn(0, 8192),
                immichPlacement = enumOr(o.optString("immichPlacement"), d.immichPlacement),
                immichUrl = o.optString("immichUrl", d.immichUrl),
                immichRange = o.optInt("immichRange", d.immichRange).coerceIn(0, 1),
                immichSlideSec = o.optInt("immichSlideSec", d.immichSlideSec).coerceIn(4, 60),
                immichCardDp = o.optInt("immichCardDp", d.immichCardDp).coerceIn(140, 600),
                immichMode = o.optInt("immichMode", d.immichMode).coerceIn(0, 1),
                immichHebYears = o.optInt("immichHebYears", d.immichHebYears).coerceIn(3, 40),
                immichHebPerYear = o.optInt("immichHebPerYear", d.immichHebPerYear).coerceIn(1, 20),
                immichCheck = o.optBoolean("immichCheck", d.immichCheck),
                immichCheckLevel = o.optInt("immichCheckLevel", d.immichCheckLevel).coerceIn(40, 90),
                cardOrder = o.optJSONArray("cardOrder")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.distinct() } ?: d.cardOrder,
                homeGrid = o.optBoolean("homeGrid", d.homeGrid),
                homeTiles = HomeLayout.fromJson(o.optJSONArray("homeTiles")),
                shabbosLayout = o.optBoolean("shabbosLayout", d.shabbosLayout),
                shabbosTiles = HomeLayout.fromJson(o.optJSONArray("shabbosTiles")),
                expressiveLayout = enumOr(o.optString("expressiveLayout"), d.expressiveLayout),
                expressive = o.optBoolean("expressive", false),
                expressivePreset = enumOr(o.optString("expressivePreset"), d.expressivePreset),
                theme = enumOr(o.optString("theme"), d.theme),
                wallpaperColors = o.optBoolean("wallpaperColors", d.wallpaperColors),
                textSizes = sizes,
                tintColors = tints,
                tintStrength = strengths,
                // Saved settings from before these existed: show every part when what is saved differs between them, so nothing is hidden.
                tintSeparate = if (o.has("tintSeparate")) o.optBoolean("tintSeparate", false) else !TintLayout.looksCombined(tints, strengths),
                textSeparate = if (o.has("textSeparate")) o.optBoolean("textSeparate", false) else !SizeLayout.looksCombined(sizes),
            )
        }
    }
}

/**
 * The newer settings. A saved copy that can't be read is first copied aside ("extras_corrupt", kept, never replaced by a later
 * failure) and the event log says so; before, the defaults were used and the next change saved them over it, so the home layout,
 * colors and music lock times were lost with no copy left.
 */
object ExtraPrefs {
    private val fallback: MutableState<Extras> = mutableStateOf(Extras())
    @Volatile private var holder: MutableState<Extras>? = null

    private fun state(): MutableState<Extras> {
        holder?.let { return it }
        if (!Prefs.ready) return fallback
        synchronized(this) {
            holder?.let { return it }
            val raw = Prefs.getCache("extras")
            // A brand new install (nothing saved yet and no camera added) starts with the starter home screen ([HomeLayout.starter]). A tablet
            // that has settings but no saved extras (an old version) keeps the layout it had: it is built from the classic settings.
            val fresh = raw == null && try { Prefs.current.cameras.isEmpty() } catch (_: Exception) { false }
            val v = try {
                if (raw == null) Extras(homeTiles = if (fresh) HomeLayout.starter() else emptyList()) else Extras.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                if (raw != null) keepCorrupt(raw)
                Extras()
            }
            val s = mutableStateOf(v)
            holder = s
            // Saved at once, so the starter screen stays what it is even if a camera is added before anything else is changed.
            if (fresh) try { Prefs.putCache("extras", v.toJson().toString()) } catch (_: Exception) {}
            return s
        }
    }

    private fun keepCorrupt(raw: String) {
        try {
            if (Prefs.getCache("extras_corrupt") == null) Prefs.putCache("extras_corrupt", raw)
            EventLog.log("Settings", "The saved layout and newer settings couldn't be read. The original is kept as extras_corrupt; restore a backup in Settings \u2192 Backup to put them back.")
        } catch (_: Exception) {
        }
    }

    val current: Extras get() = state().value

    @Synchronized
    fun update(transform: (Extras) -> Extras) {
        val s = state()
        val next = transform(s.value)
        s.value = next
        if (Prefs.ready) Prefs.putCache("extras", next.toJson().toString())
        AppState.touch()
    }
}
