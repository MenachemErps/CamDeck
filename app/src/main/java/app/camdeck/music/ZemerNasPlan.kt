package app.camdeck.music

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the Zemer-to-NAS copy ([ZemerNasCopy]) does with each song Zemer has saved on the tablet, worked out without Android or the
 * network, so it is unit tested (ZemerNasPlanTest, ZemerNasRecopyTest, ZemerNasReadBackTest).
 *
 *  - Where a song goes: `<folder>\<album artist>\<album>\NN Title.ext`, like the CD ripper and most music libraries lay out music, so
 *    the network share lists it as one album and its `cover.jpg` is found ([MusicCache] looks for one in the song's folder).
 *    Names are made safe for any NAS: no \ / : * ? " < > |, no control characters, no trailing dots or spaces, at most 120 characters.
 *    The copy fills in missing album artists first ([ZemerNasTags]), so an album with a guest song stays in one folder.
 *  - Two songs that would get the same name in one folder get " (2)", " (3)". A numbered name is never one another song already has
 *    (a song really titled "X (2)" next to two songs titled "X" used to share a file with the second one).
 *  - With MP3 on ([plan]'s `mp3`), a song that is not already an MP3 is named `NN Title.mp3` and marked to be converted
 *    ([Copy.convert]); the copy falls back to the original file when it can't be.
 *  - Recopy as MP3 puts each MP3 next to the Ogg it replaces, under the Ogg's own name ([inOldFolders]), so an album that is
 *    already on the share stays in the folder it is in.
 *  - What has been copied is remembered ([Ledger]) by the song's tablet id, size and change time, with the place on the share and
 *    whether the copy was checked. A song that changed on the tablet is copied again. A converted song's file on the share has its
 *    own size ([Entry.nasSize]), not the tablet file's.
 *  - Checked means the server confirmed the size and the bytes sent match the file. [Entry.readBack] says the copy was also read back
 *    from the NAS and compared byte for byte; only such a copy may let the tablet's file be deleted ([Ledger.mayDelete]). Quick check
 *    (MP3s only, off by default) skips the read-back; those songs are on the NAS ([Ledger.onNas]) but are never offered for removal.
 *  - Recopy as MP3: a song whose checked copy on the share is its original Ogg file ([Ledger.copiedAsOriginal]) can be done again
 *    as an MP3.
 *  - Zemer's own folders (Dec 16): Zemer saves a song as `Music/Zemer/<artist>/<album>/<title>.ogg`. The artist and album folder names
 *    ride along on each song ([LocalSong.folderArtist], [LocalSong.folderAlbum]; read by [zemerFolders]) and [ZemerNasTags] uses them
 *    for what the tags leave blank, so a song with no artist tag is no longer filed under "Unknown artist".
 */
object ZemerNasPlan {
    /** One song Zemer saved on the tablet, as Android's media list has it. */
    data class LocalSong(
        val id: Long,
        val title: String,
        val artist: String,
        val albumArtist: String,
        val album: String,
        /** Its number on the album, 0 when unknown. */
        val track: Int,
        /** The file's name on the tablet ("Neshama.ogg"). */
        val displayName: String,
        val size: Long,
        /** When it last changed, in seconds (Android's DATE_MODIFIED). */
        val modified: Long,
        /** The artist folder Zemer saved it in (`Music/Zemer/<artist>/...`), or "" when that isn't known. Not part of [fingerprint]. */
        val folderArtist: String = "",
        /** The album folder inside it (`Music/Zemer/<artist>/<album>/`), or "". */
        val folderAlbum: String = "",
    ) {
        /** Same song, same file: id, size and change time. */
        val fingerprint: String get() = "$id:$size:$modified"
    }

    /**
     * The artist and album folder names of a song's folder on the tablet, like `Music/Zemer/Avraham Fried/Avraham Fried's Hebrew Hits/`
     * (Android's RELATIVE_PATH; either kind of slash, with or without a slash at the end). The names are the first two folders after
     * "Zemer". "" for one that isn't there, or for a folder that isn't in Zemer's. (pure, unit-tested)
     */
    fun zemerFolders(folder: String): Pair<String, String> {
        val parts = folder.replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() }
        val at = parts.indexOfFirst { it.equals("Zemer", ignoreCase = true) }
        if (at < 0) return "" to ""
        val rest = parts.drop(at + 1)
        return (rest.getOrNull(0) ?: "") to (rest.getOrNull(1) ?: "")
    }

    /** [convert]: the song is to be turned into an MP3 on the way (its [path] then ends in .mp3). */
    data class Copy(val song: LocalSong, val folder: String, val path: String, val convert: Boolean = false)

    private val BAD = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** A name that is safe as a file or folder name on any NAS. Never empty. */
    fun safeName(s: String, fallback: String = "Unknown"): String {
        var t = BAD.replace(s, "_").trim()
        while (t.endsWith(".") || t.endsWith(" ")) t = t.dropLast(1)
        if (t.length > 120) t = t.take(120).trimEnd('.', ' ')
        if (t.isEmpty() || t == "." || t == "..") t = fallback
        return t
    }

    /** The file type of a song on the tablet ("ogg"), from its name. */
    fun ext(displayName: String): String {
        val e = displayName.substringAfterLast('.', "").lowercase()
        return if (e.isNotEmpty() && e.length <= 5 && e.all { it.isLetterOrDigit() }) e else "ogg"
    }

    /** True when [s] is to be converted for MP3: anything that is not an MP3 already. */
    fun needsMp3(s: LocalSong): Boolean = ext(s.displayName) != "mp3"

    /** `<root>\<album artist>\<album>` for [s]. */
    fun folderOf(root: String, s: LocalSong): String {
        val artist = safeName(s.albumArtist.ifBlank { s.artist }, "Unknown artist")
        val album = safeName(s.album, "Singles")
        return listOf(root, artist, album).flatMap { it.replace('/', '\\').split('\\') }.filter { it.isNotEmpty() }.joinToString("\\")
    }

    /** `NN Title.ext` (or `Title.ext` with no track number); `.mp3` when [mp3] is on and the song isn't an MP3 already. */
    fun fileNameOf(s: LocalSong, mp3: Boolean = false): String {
        val stem = s.displayName.substringBeforeLast('.', s.displayName)
        val title = safeName(s.title.ifBlank { stem }, "Track")
        val nn = if (s.track in 1..999) String.format(java.util.Locale.US, "%02d ", s.track) else ""
        val type = if (mp3 && needsMp3(s)) "mp3" else ext(s.displayName)
        return safeName(nn + title, "Track") + "." + type
    }

    /**
     * Where each song goes, in album order, with clashing names numbered. Every path is different (ignoring case, as a Windows or
     * SMB share does): a numbered name that is itself taken goes on to the next number.
     */
    fun plan(songs: List<LocalSong>, root: String, mp3: Boolean = false): List<Copy> {
        val used = HashSet<String>()
        val next = HashMap<String, Int>()
        return songs.sortedWith(compareBy<LocalSong>({ folderOf(root, it).lowercase() }, { if (it.track > 0) it.track else 9999 }, { it.title.lowercase() }))
            .map { s ->
                val folder = folderOf(root, s)
                val name = fileNameOf(s, mp3)
                val base = (folder + "\\" + name).lowercase()
                var finalName = name
                if (!used.add((folder + "\\" + finalName).lowercase())) {
                    var n = next[base] ?: 2
                    while (true) {
                        finalName = name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.')
                        n++
                        if (used.add((folder + "\\" + finalName).lowercase())) break
                    }
                    next[base] = n
                }
                Copy(s, folder, folder + "\\" + finalName, convert = mp3 && needsMp3(s))
            }
    }

    /**
     * Recopy as MP3 (review pass 9): the songs of [redo] that are to be converted go into the folder their copy in [ledger] is in,
     * named like it with `.mp3`, instead of where [plan] would put a new copy. Album artists are now filled in before planning, so the
     * new place could be another folder: the MP3s then ended up apart from the album's cover and its other songs, and with "Remove
     * Ogg" the old folder was left holding only its `cover.jpg`. Every path stays different (ignoring case); the other songs are left
     * as they are (pure, unit-tested).
     */
    fun inOldFolders(plan: List<Copy>, redo: Set<Long>, ledger: Ledger): List<Copy> {
        if (redo.isEmpty()) return plan
        fun oldPath(c: Copy): String? {
            if (!c.convert || c.song.id !in redo) return null
            val p = ledger.entries[c.song.id]?.path ?: return null
            val folder = p.substringBeforeLast('\\', "")
            val name = p.substringAfterLast('\\')
            return if (folder.isEmpty() || name.substringBeforeLast('.', "").isEmpty()) null else p
        }
        val used = HashSet<String>()
        for (c in plan) if (oldPath(c) == null) used += c.path.lowercase()
        return plan.map { c ->
            val p = oldPath(c) ?: return@map c
            val folder = p.substringBeforeLast('\\')
            val stem = p.substringAfterLast('\\').substringBeforeLast('.')
            var name = "$stem.mp3"
            var n = 2
            while (!used.add((folder + "\\" + name).lowercase())) {
                name = "$stem ($n).mp3"
                n++
            }
            c.copy(folder = folder, path = folder + "\\" + name)
        }
    }

    // ------------------------------------------------------------ what has been copied

    /**
     * One copied song: where it went, how big the tablet's file was, and whether the copy was checked.
     * [nasSize] is the size of the file on the share: the same as [size] for a plain copy, the MP3's own size for a converted song.
     * [readBack] is false only for a copy made with Quick check: it wasn't read back from the NAS, so the tablet's file may not go.
     */
    data class Entry(
        val fingerprint: String, val path: String, val size: Long, val verified: Boolean, val nasSize: Long = size, val readBack: Boolean = true,
    )

    /** Copied songs by tablet id. Read and written as JSON; anything unreadable is an empty ledger. */
    class Ledger(entries: Map<Long, Entry> = emptyMap()) {
        private val map = HashMap(entries)
        val entries: Map<Long, Entry> get() = map

        /** True when [s] was copied as it is now (same id, size and change time). */
        fun isCopied(s: LocalSong): Boolean = map[s.id]?.fingerprint == s.fingerprint

        /** True when [s] is on the share as it is now and the copy was checked (read back or not). What the card counts as on the NAS. */
        fun onNas(s: LocalSong): Boolean = map[s.id]?.let { it.fingerprint == s.fingerprint && it.verified } == true

        /** True when [s] was copied as it is now and the copy was read back and matched byte for byte: only then may the tablet's file go. */
        fun mayDelete(s: LocalSong): Boolean =
            map[s.id]?.let { it.fingerprint == s.fingerprint && it.verified && it.readBack && it.size == s.size } == true

        /**
         * True when [s] is on the share as its original file (an Ogg, not an MP3), copied as it is now and checked, and it isn't an MP3
         * itself: Recopy as MP3 can make an MP3 of it.
         */
        fun copiedAsOriginal(s: LocalSong): Boolean {
            val e = map[s.id] ?: return false
            return e.fingerprint == s.fingerprint && e.verified && needsMp3(s) && !e.path.endsWith(".mp3", ignoreCase = true)
        }

        fun put(s: LocalSong, path: String, verified: Boolean, nasSize: Long = s.size, readBack: Boolean = true) {
            map[s.id] = Entry(s.fingerprint, path, s.size, verified, nasSize, readBack)
        }

        fun remove(id: Long) {
            map.remove(id)
        }

        /** Forgets songs that are no longer on the tablet and were never checked (nothing to delete or skip for them). */
        fun prune(present: Set<Long>) {
            map.keys.retainAll { it in present || map[it]?.verified == true }
        }

        /** Forgets every ledger entry whose song is no longer in the refreshed Zemer download list. */
        fun forgetMissing(present: Set<Long>): Int {
            val before = map.size
            map.keys.retainAll { it in present }
            return before - map.size
        }

        fun toJson(): String {
            val a = JSONArray()
            for ((id, e) in map) {
                a.put(
                    JSONObject().put("id", id).put("fp", e.fingerprint).put("p", e.path).put("s", e.size).put("v", e.verified).put("n", e.nasSize)
                        .put("r", e.readBack)
                )
            }
            return a.toString()
        }

        companion object {
            fun fromJson(text: String?): Ledger {
                if (text.isNullOrBlank()) return Ledger()
                return try {
                    val a = JSONArray(text)
                    val out = HashMap<Long, Entry>()
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        val id = o.optLong("id", -1)
                        val fp = o.optString("fp")
                        val p = o.optString("p")
                        if (id < 0 || fp.isEmpty() || p.isEmpty()) continue
                        val size = o.optLong("s", -1)
                        // An entry saved before MP3 existed has no "n": its file on the share is the same size as the tablet's.
                        // An entry saved before Quick check existed has no "r": every copy was read back then.
                        out[id] = Entry(fp, p, size, o.optBoolean("v", false), o.optLong("n", size), o.optBoolean("r", true))
                    }
                    Ledger(out)
                } catch (_: Exception) {
                    Ledger()
                }
            }
        }
    }
}
