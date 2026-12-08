package app.camdeck.data

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import app.camdeck.AppState
import org.json.JSONObject

/**
 * Settings added after the main settings format: the music tile, the Shabbos music lock, when the
 * Shabbos zmanim show, and the vort test mode. Kept in their own small store so the main settings
 * format didn't change. Backed by Compose state, so every screen that reads [ExtraPrefs.current]
 * redraws as soon as one changes. Not part of Settings → Backup → Export.
 */
data class Extras(
    val musicPlacement: Placement = Placement.SIDE,
    val musicShabbosBlock: Boolean = true,
    val musicBlockBeforeMin: Int = 20,
    val musicBlockAfterMin: Int = 10,
    val zShabbosDays: Int = 7,          // candle lighting / Shabbos ends shown within this many days (7 = all week)
    val vortTestMode: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("musicPlacement", musicPlacement.name).put("musicShabbosBlock", musicShabbosBlock)
        .put("musicBlockBeforeMin", musicBlockBeforeMin).put("musicBlockAfterMin", musicBlockAfterMin)
        .put("zShabbosDays", zShabbosDays).put("vortTestMode", vortTestMode)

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
            )
        }
    }
}

object ExtraPrefs {
    // Created on first use (after Prefs.init), so reading it never writes state during drawing.
    private val holder: MutableState<Extras> by lazy {
        val raw = Prefs.getCache("extras")
        val v = try { if (raw == null) Extras() else Extras.fromJson(JSONObject(raw)) } catch (_: Exception) { Extras() }
        mutableStateOf(v)
    }

    val current: Extras get() = holder.value

    @Synchronized
    fun update(transform: (Extras) -> Extras) {
        val next = transform(holder.value)
        holder.value = next
        Prefs.putCache("extras", next.toJson().toString())
        AppState.touch()
    }
}
