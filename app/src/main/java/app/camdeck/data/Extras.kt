package app.camdeck.data

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import app.camdeck.AppState
import org.json.JSONObject

/**
 * Settings added after the main settings format: the music tile, the Shabbos music lock, when the
 * Shabbos zmanim show, the vort test mode, the invitation-scan limits, the network-music cache and
 * the Immich photo card, the order of the dashboard cards and the home screen grid. Kept in their
 * own small store so the main settings format didn't change.
 * Backed by Compose state, so every screen that reads [ExtraPrefs.current] redraws as soon as one
 * changes. Included in the automatic backup file (under "extras"), not in Settings → Backup → Export.
 * The Immich API key is NOT here: it is kept encrypted by [app.camdeck.info.ImmichMemories].
 */
data class Extras(
    val musicPlacement: Placement = Placement.SIDE,
    val musicShabbosBlock: Boolean = true,
    val musicBlockBeforeMin: Int = 20,
    val musicBlockAfterMin: Int = 10,
    val zShabbosDays: Int = 7,          // candle lighting / Shabbos ends shown within this many days (7 = all week)
    val vortTestMode: Boolean = false,
    val inviteDailyLimit: Int = 0,      // invitation scans per day (0 = no limit)
    val inviteMonthlyLimit: Int = 0,    // invitation scans per calendar month (0 = no limit)
    val musicCacheMb: Int = 1024,       // network music kept on the tablet (0 = off)
    val immichPlacement: Placement = Placement.OFF,
    val immichUrl: String = "",
    val immichRange: Int = 0,           // 0 = today's memories, 1 = the last 7 days
    val immichSlideSec: Int = 10,
    val immichCardDp: Int = 240,        // card height in the side panel
    /** Order of the cards on the dashboard, by card key ("weather", "month", "photos", "w12"…). Missing keys go last. */
    val cardOrder: List<String> = emptyList(),
    /** Main screen as a drag-and-drop grid of tiles (false = the classic side panel / strips layout). */
    val homeGrid: Boolean = true,
    /** The grid. Empty = built from the classic layout settings until you edit it. */
    val homeTiles: List<HomeTile> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("musicPlacement", musicPlacement.name).put("musicShabbosBlock", musicShabbosBlock)
        .put("musicBlockBeforeMin", musicBlockBeforeMin).put("musicBlockAfterMin", musicBlockAfterMin)
        .put("zShabbosDays", zShabbosDays).put("vortTestMode", vortTestMode)
        .put("inviteDailyLimit", inviteDailyLimit).put("inviteMonthlyLimit", inviteMonthlyLimit)
        .put("musicCacheMb", musicCacheMb)
        .put("immichPlacement", immichPlacement.name).put("immichUrl", immichUrl)
        .put("immichRange", immichRange).put("immichSlideSec", immichSlideSec).put("immichCardDp", immichCardDp)
        .put("cardOrder", org.json.JSONArray(cardOrder))
        .put("homeGrid", homeGrid)
        .put("homeTiles", HomeLayout.toJson(homeTiles))

    companion object {
        fun fromJson(o: JSONObject): Extras {
            val d = Extras()
            return Extras(
                musicPlacement = enumOr(o.optString("musicPlacement"), d.musicPlacement),
                musicShabbosBlock = o.optBoolean("musicShabbosBlock", d.musicShabbosBlock),
                musicBlockBeforeMin = o.optInt("musicBlockBeforeMin", d.musicBlockBeforeMin),
                musicBlockAfterMin = o.optInt("musicBlockAfterMin", d.musicBlockAfterMin),
                zShabbosDays = o.optInt("zShabbosDays", d.zShabbosDays),
                vortTestMode = o.optBoolean("vortTestMode", d.vortTestMode),
                inviteDailyLimit = o.optInt("inviteDailyLimit", d.inviteDailyLimit).coerceAtLeast(0),
                inviteMonthlyLimit = o.optInt("inviteMonthlyLimit", d.inviteMonthlyLimit).coerceAtLeast(0),
                musicCacheMb = o.optInt("musicCacheMb", d.musicCacheMb).coerceIn(0, 8192),
                immichPlacement = enumOr(o.optString("immichPlacement"), d.immichPlacement),
                immichUrl = o.optString("immichUrl", d.immichUrl),
                immichRange = o.optInt("immichRange", d.immichRange).coerceIn(0, 1),
                immichSlideSec = o.optInt("immichSlideSec", d.immichSlideSec).coerceIn(4, 60),
                immichCardDp = o.optInt("immichCardDp", d.immichCardDp).coerceIn(140, 600),
                cardOrder = o.optJSONArray("cardOrder")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.distinct() } ?: d.cardOrder,
                homeGrid = o.optBoolean("homeGrid", d.homeGrid),
                homeTiles = HomeLayout.fromJson(o.optJSONArray("homeTiles")),
            )
        }
    }
}

object ExtraPrefs {
    /** Defaults (lock on) used only if something asks before the saved settings are loaded. Never saved. */
    private val fallback: MutableState<Extras> = mutableStateOf(Extras())
    @Volatile private var holder: MutableState<Extras>? = null

    /**
     * The saved settings, loaded on first use after [Prefs.init]. Before, a read that happened before
     * Prefs was loaded would have kept the defaults for the rest of the run and ignored your choices.
     */
    private fun state(): MutableState<Extras> {
        holder?.let { return it }
        if (!Prefs.ready) return fallback
        synchronized(this) {
            holder?.let { return it }
            val raw = Prefs.getCache("extras")
            val v = try { if (raw == null) Extras() else Extras.fromJson(JSONObject(raw)) } catch (_: Exception) { Extras() }
            val s = mutableStateOf(v)
            holder = s
            return s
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
