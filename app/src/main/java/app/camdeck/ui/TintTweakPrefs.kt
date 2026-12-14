package app.camdeck.ui

import androidx.compose.runtime.mutableIntStateOf
import app.camdeck.data.Prefs

/**
 * The saved tunings of the colored parts (brightness, saturation, text color: [TintTweak]), by [TintSlot] key. Kept in the app's small settings
 * cache, not in the main settings document, so a problem here can never touch the settings; the color and the transparency of a part stay
 * where they were (the extra settings). The cost: these tunings are not part of the settings backup or the copy-and-paste export, while the
 * colors and transparencies still are.
 *
 * Reading is safe from composition: [of] notes a change counter that is bumped only when something is set or cleared (always from a click, never
 * while drawing), so what shows a part's colors is redrawn when it changes. Anything that can't be read or saved is skipped; nothing here
 * throws. With nothing tuned, nothing is stored.
 */
object TintTweakPrefs {
    private const val KEY = "tint_tweaks"
    private val version = mutableIntStateOf(0)
    @Volatile private var map: Map<String, TintTweak> = emptyMap()
    @Volatile private var loaded = false

    private fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        try {
            map = TintTweakCodec.decode(Prefs.getCache(KEY), TintSlot.entries.map { it.key }.toSet())
        } catch (_: Throwable) {
        }
    }

    /** The tuning of the part with [key] (nothing tuned when it has none). */
    @Suppress("UNUSED_EXPRESSION")
    fun of(key: String): TintTweak {
        load()
        version.intValue
        return map[key] ?: TintTweak()
    }

    private fun changed() {
        version.intValue = version.intValue + 1
        try {
            Prefs.putCache(KEY, TintTweakCodec.encode(map))
        } catch (_: Throwable) {
        }
    }

    fun set(key: String, change: (TintTweak) -> TintTweak) {
        if (!Prefs.ready) return
        load()
        val next = change(map[key] ?: TintTweak()).clamped()
        map = if (next.isDefault) map - key else map + (key to next)
        changed()
    }

    fun clear(key: String) {
        if (!Prefs.ready) return
        load()
        if (!map.containsKey(key)) return
        map = map - key
        changed()
    }

    fun clearAll() {
        if (!Prefs.ready) return
        load()
        if (map.isEmpty()) return
        map = emptyMap()
        changed()
    }
}
