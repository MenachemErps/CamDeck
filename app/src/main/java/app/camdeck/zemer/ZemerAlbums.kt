package app.camdeck.zemer

import app.camdeck.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Small pure helpers for naming Zemer songs, artists and albums. No Android in here, so every rule can be tested. */
object ZemerNames {
    /** The album a song is filed under when nothing is known about its album. */
    const val OTHER = "Other songs"

    private val MARKS = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val SPACES = Regex("\\s+")

    /** "A, B" becomes ["A", "B"], each in its own spelling (Zemer joins the artists of a song with a comma and a space). */
    fun credits(credit: String): List<String> = credit.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * The artist a song is filed under: the first credited artist that is approved, so a song by "A, B" sits under A when A is approved
     * and under B when only B is. [approved] holds names already passed through [ZemerRules.normalize]. When none is approved (never
     * for a song that is listed), the first credited artist; "" when there is no credit at all.
     */
    fun ownerKey(credit: String, approved: Set<String>): String {
        val names = credits(credit)
        names.firstOrNull { ZemerRules.normalize(it) in approved }?.let { return ZemerRules.normalize(it) }
        val whole = ZemerRules.normalize(credit)
        if (whole.isNotEmpty() && whole in approved) return whole
        return names.firstOrNull()?.let { ZemerRules.normalize(it) }.orEmpty()
    }

    /** An album title as it is shown and compared: no direction marks, one space between words. */
    fun cleanAlbum(raw: String): String = raw.replace(MARKS, "").replace(SPACES, " ").trim()

    /** A folder name part: a "/" would start a new folder level, so it becomes "-". */
    fun folderPart(s: String, fallback: String): String = s.replace('/', '-').trim().ifBlank { fallback }

    /** The id of the album [album] of [owner]: the same for the same album, whatever the spelling case or spacing. */
    fun albumKey(owner: String, album: String): String = "album:" + ZemerRules.normalize(owner) + "|" + ZemerRules.normalize(album)

    /** The id of the "Other songs" pile of [owner]. */
    fun otherKey(owner: String): String = "other:" + ZemerRules.normalize(owner)
}

/**
 * What is known about which album a song is on: song id -> album title. Zemer's browse lists and search give no album for a song, but
 * the queue Zemer builds for it does, so these are learned from the queue (see [ZemerRemote.learnFrom]) and kept.
 *
 * When there are more than [max], the song that was seen LEAST RECENTLY is forgotten first. Before, the order was only the order in
 * which an album was first or last changed, so a song played every day could be forgotten before one that was learned once and never
 * seen again. Seeing a song again (it is in the queue Zemer reports) now counts as seeing it. No Android, so it can be tested.
 */
class AlbumMemory(private val max: Int = 6000) {
    private val map = LinkedHashMap<String, String>()

    /** What [learnAllSeen] did: [changed] when an album was new or different, [moved] when only the seen-order changed. */
    data class Learned(val changed: Boolean, val moved: Boolean)

    @Synchronized fun get(id: String): String? = map[id]

    @Synchronized fun size(): Int = map.size

    /** The song ids from the least recently seen to the most recently seen. */
    @Synchronized fun ids(): List<String> = map.keys.toList()

    /** True when this is new or changed. A blank id or album is ignored. Seeing a song again moves it to the newest place either way. */
    @Synchronized fun learn(id: String, album: String): Boolean {
        val a = ZemerNames.cleanAlbum(album)
        if (id.isBlank() || a.isEmpty()) return false
        val old = map.remove(id)
        map[id] = a
        while (map.size > max) map.remove(map.keys.first())
        return old != a
    }

    /** True when anything was new or changed. */
    @Synchronized fun learnAll(pairs: List<Pair<String, String>>): Boolean = learnAllSeen(pairs).changed

    /**
     * Learns [pairs] and also says whether the seen-order changed when no album did. That order decides what is forgotten first, so
     * it has to be saved too; before, a song that was only seen again moved to the newest place in memory but the saved copy kept
     * the old order, and after a restart it could be the first one forgotten.
     */
    @Synchronized fun learnAllSeen(pairs: List<Pair<String, String>>): Learned {
        val n = pairs.size
        val tailBefore = if (n == 0) emptyList() else map.keys.toList().takeLast(n)
        var changed = false
        for ((id, album) in pairs) if (learn(id, album)) changed = true
        val moved = !changed && n > 0 && map.keys.toList().takeLast(n) != tailBefore
        return Learned(changed, moved)
    }

    @Synchronized fun toJson(): JSONObject {
        val o = JSONObject()
        for ((k, v) in map) o.put(k, v)
        return o
    }

    @Synchronized fun fromJson(o: JSONObject) {
        map.clear()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.optString(k)
            if (k.isNotBlank() && v.isNotBlank()) map[k] = v
        }
        while (map.size > max) map.remove(map.keys.first())
    }

    /**
     * Reads a saved copy in UNDER what is already here: the saved songs count as seen longer ago, and a song already here keeps its
     * album and stays newest. Used when songs were learned before the saved copy could be read, so neither side is lost.
     */
    @Synchronized fun loadUnder(o: JSONObject) {
        val here = LinkedHashMap(map)
        fromJson(o)
        for ((k, v) in here) {
            map.remove(k)
            map[k] = v
        }
        while (map.size > max) map.remove(map.keys.first())
    }
}

/**
 * The remembered albums of Zemer songs, kept in the same private cache file as the other music settings.
 *
 * [learnAll] is called on the main thread (from the player's queue listener). Writing the whole list to storage there made the screen
 * stutter whenever something new was learned, so the write now happens a couple of seconds later on a background thread, and only
 * once for a burst of changes. Songs that were only seen again are saved the same way (their order decides what is forgotten first),
 * but they don't make the Library file songs again, since no album changed.
 *
 * Songs can be learned before the saved copy could be read (storage not ready at startup). The saved copy is then read in under them,
 * and nothing is saved before it was read. Before, the first save wrote the few songs just learned over the whole saved copy (up to
 * 6000 albums), or reading the saved copy later threw away what had just been learned.
 */
object ZemerAlbums {
    private const val KEY = "zemer_albums"
    private const val SAVE_AFTER_MS = 2_000L
    private val memory = AlbumMemory()
    private val _version = MutableStateFlow(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null

    /** Goes up whenever something new was learned, so the Library can file songs again. */
    val version: StateFlow<Int> = _version
    @Volatile private var loaded = false

    fun load() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            try {
                Prefs.getCache(KEY)?.let { memory.loadUnder(JSONObject(it)) }
            } catch (_: Exception) {
            }
            _version.value = _version.value + 1
        }
    }

    fun albumOf(songId: String): String? {
        load()
        return memory.get(songId)
    }

    /** Learns albums from (song id, album title) pairs. True when anything was new. */
    fun learnAll(pairs: List<Pair<String, String>>): Boolean {
        load()
        val r = memory.learnAllSeen(pairs)
        if (r.changed || r.moved) scheduleSave()
        if (!r.changed) return false
        _version.value = _version.value + 1
        return true
    }

    private fun scheduleSave() {
        synchronized(this) {
            saveJob?.cancel()
            saveJob = scope.launch {
                delay(SAVE_AFTER_MS)
                try {
                    // Read the saved copy in first if that hasn't happened yet, so this never writes over it with a partial memory.
                    load()
                    if (loaded && Prefs.ready) Prefs.putCache(KEY, memory.toJson().toString())
                } catch (_: Exception) {
                }
            }
        }
    }
}
