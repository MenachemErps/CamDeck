package app.camdeck.data

import app.camdeck.spotify.SpotifyConfig
import app.camdeck.zemer.ZemerConfig
import org.json.JSONObject

/**
 * The parts of a backup file that are neither the main settings nor the "extras": the small settings that live in their own stores. Pure (no
 * Android), so it is unit tested; [AutoBackup] does the reading and the applying.
 *
 * Before Dec 14 a backup held only the main settings and the extras, so a new tablet got its cameras, events, layout and colors but lost the
 * UniFi detection choices, each camera's movement zones, the Zemer approved artists, the detection and color-shade choices and the photo
 * search choices. These are the parts, under "more" in the file:
 *  - "unifi": the UniFi detections settings, [UnifiBackup]. Never the API key (the key stays on the tablet it was typed on).
 *  - "motion": each camera's movement detection (on or off, sensitivity, zones, line); written by `MotionJson`.
 *  - "zemer": whether Zemer is on, the approved artists, when it locks again, and "guard everything". **Never the Zemer PIN** ([zemerJson]).
 *  - "spotify": whether Spotify is on, the public client id and the approved artists ([spotifyJson]). **Never the chosen device** (it belongs to
 *    the tablet it was chosen on) **and never a login token**: on a new tablet, sign in and choose its Spotify again.
 *  - "cache": the small settings kept as text under [CACHE_KEYS], copied as they are ([cacheJson], [cacheEntries]).
 *
 * Not in a backup, on purpose: every key and password (API keys, the GitHub token, the Settings PIN, the Zemer PIN, camera and Kasa and network
 * share passwords), the choice of photo source (a folder on the tablet is a permission that does not move to another tablet), widgets, and
 * everything that is only a cache (learned albums, the song list, saved detections).
 */
object BackupMore {
    /**
     * Small settings saved as one piece of text each, in the app's cache store: What moved (animals and the rest), one picture per visit, one
     * picture per moment, the brightness / saturation / text color of the colored parts, how wide the Hebrew-date photo search is, and the photo
     * info button. Only these keys are ever copied, in either direction.
     */
    val CACHE_KEYS: List<String> = listOf(
        "motion_ai",
        "det_group_mode", "det_group_sec",
        "det_cross_on", "det_cross_sec", "det_cross_pick",
        "tint_tweaks",
        "heb_span", "heb_span_min",
        "photo_labels_on",
        // UniFi video clips: the switch and the length. Never "clip_local_login" (the saved UniFi user and password).
        "clip_on", "clip_sec",
    )

    /** A value longer than this is not one of these settings (the longest is a few hundred characters) and is left out. */
    const val MAX_VALUE = 20_000

    /** The cache settings as they are now: only the known keys that have a value, none too long. A read that fails leaves that key out. */
    fun cacheJson(read: (String) -> String?): JSONObject {
        val o = JSONObject()
        for (k in CACHE_KEYS) {
            val v = try { read(k) } catch (_: Exception) { null }
            if (v != null && v.length <= MAX_VALUE) o.put(k, v)
        }
        return o
    }

    /** What a backup's "cache" part says: only the known keys, only text, none too long. Anything else in it is ignored. */
    fun cacheEntries(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in CACHE_KEYS) {
            if (!o.has(k)) continue
            val v = o.opt(k)
            if (v is String && v.length <= MAX_VALUE) out[k] = v
        }
        return out
    }

    /** Zemer's settings for the file: the PIN (its salt, hash and length) is blanked, so it is never written. */
    fun zemerJson(c: ZemerConfig): JSONObject = c.copy(pinSalt = "", pinHash = "", pinLength = 0).toJson()

    /** Spotify's settings for the file: on / off, client id and approved artists. The chosen device ("dev", "devn") is left out, and no token is ever in the config. */
    fun spotifyJson(c: SpotifyConfig): JSONObject = c.toJson().also {
        it.remove("dev")
        it.remove("devn")
    }

    /**
     * [current] with the settings of a backup's "spotify" part put in. The tablet keeps its own chosen device. A part that is missing
     * leaves the tablet's own value; a client id that is blank in the file doesn't erase this tablet's.
     */
    fun spotifyMerged(current: SpotifyConfig, o: JSONObject): SpotifyConfig {
        val r = SpotifyConfig.fromJson(o)
        return current.copy(
            enabled = if (o.has("on")) r.enabled else current.enabled,
            clientId = if (o.has("cid") && r.clientId.isNotBlank()) r.clientId else current.clientId,
            approved = if (o.has("ok")) r.approved else current.approved,
        )
    }

    /** [current] with the settings of a backup's "zemer" part put in; the PIN stays the one on this tablet. */
    fun zemerMerged(current: ZemerConfig, o: JSONObject): ZemerConfig {
        val r = ZemerConfig.fromJson(o)
        return current.copy(enabled = r.enabled, approved = r.approved, relockMinutes = r.relockMinutes, guardAll = r.guardAll)
    }
}

/**
 * The UniFi detections settings that go in a backup (never the API key). Every field can be missing (null): then the tablet's own value is kept
 * when the backup is restored. [sideRight] is which side the strip is on (false = left).
 */
data class UnifiBackup(
    val enabled: Boolean? = null,
    val host: String? = null,
    val peopleOnly: Boolean? = null,
    val sideRight: Boolean? = null,
    val keepMinutes: Int? = null,
    val maxShown: Int? = null,
    val trustSelfSigned: Boolean? = null,
    val closeSeconds: Int? = null,
    /** CamDeck camera id -> Protect camera id ("*" = all, "" = none). */
    val links: Map<String, String>? = null,
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        enabled?.let { o.put("enabled", it) }
        host?.let { o.put("host", it) }
        peopleOnly?.let { o.put("peopleOnly", it) }
        sideRight?.let { o.put("sideRight", it) }
        keepMinutes?.let { o.put("keepMinutes", it) }
        maxShown?.let { o.put("maxShown", it) }
        trustSelfSigned?.let { o.put("trustSelfSigned", it) }
        closeSeconds?.let { o.put("closeSeconds", it) }
        links?.let { m -> o.put("links", JSONObject().also { j -> m.forEach { (k, v) -> j.put(k, v) } }) }
        return o
    }

    companion object {
        const val MAX_HOST = 253
        const val MAX_LINKS = 50
        const val MAX_ID = 100

        /** Reads what is there and nothing else: a value of the wrong type is a missing one; text is cut to a sane length. Null for no part at all. */
        fun fromJson(o: JSONObject?): UnifiBackup? {
            if (o == null) return null
            fun bool(k: String): Boolean? = if (o.opt(k) is Boolean) o.optBoolean(k) else null
            fun int(k: String): Int? = if (o.opt(k) is Number) o.optInt(k) else null
            val host = if (o.opt("host") is String) o.optString("host").trim().take(MAX_HOST) else null
            val links = o.optJSONObject("links")?.let { j ->
                val out = LinkedHashMap<String, String>()
                j.keys().forEach { k ->
                    val v = j.opt(k)
                    if (v is String && k.length <= MAX_ID && v.length <= MAX_ID && out.size < MAX_LINKS) out[k] = v
                }
                out
            }
            return UnifiBackup(
                bool("enabled"), host, bool("peopleOnly"), bool("sideRight"), int("keepMinutes"), int("maxShown"),
                bool("trustSelfSigned"), int("closeSeconds"), links,
            )
        }
    }
}
