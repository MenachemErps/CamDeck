package app.camdeck.data

import app.camdeck.protect.ProtectPrefs
import org.json.JSONArray
import org.json.JSONObject

/** One kind of key's part of the backup: its text and how many keys it holds. */
class KeyPart(val json: JSONObject, val count: Int)

/**
 * One place that keeps keys. Another module can add its own source to [KeyVault.sources] without the others knowing
 * about it. [export] returns null when there is nothing to save.
 */
interface KeySource {
    val id: String
    fun export(): KeyPart?

    /** Puts the keys back. Returns how many were restored. */
    fun import(part: JSONObject): Int
}

/** The main AI key, the Google weather key and the update token from the settings. */
private object SettingsKeySource : KeySource {
    override val id = "settings"

    override fun export(): KeyPart? {
        val s = Prefs.current
        val o = JSONObject()
        if (s.visionKey.isNotBlank()) o.put("visionKey", s.visionKey)
        if (s.googleWeatherKey.isNotBlank()) o.put("googleWeatherKey", s.googleWeatherKey)
        if (s.updateToken.isNotBlank()) o.put("updateToken", s.updateToken)
        return if (o.length() == 0) null else KeyPart(o, o.length())
    }

    override fun import(part: JSONObject): Int {
        val v = part.optString("visionKey")
        val g = part.optString("googleWeatherKey")
        val t = part.optString("updateToken")
        val n = listOf(v, g, t).count { it.isNotBlank() }
        if (n == 0) return 0
        // Only what the backup has: a key that isn't in it is left as it is.
        Prefs.update { s ->
            s.copy(visionKey = v.ifBlank { s.visionKey }, googleWeatherKey = g.ifBlank { s.googleWeatherKey }, updateToken = t.ifBlank { s.updateToken })
        }
        return n
    }
}

/** The backup AI keys (Settings \u2192 AI & API keys). */
private object AiBackupKeySource : KeySource {
    override val id = "ai"

    override fun export(): KeyPart? {
        val list = AiKeys.current()
        if (list.isEmpty()) return null
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        return KeyPart(JSONObject().put("list", a), list.size)
    }

    /**
     * The list holds at most [AiKeys.MAX] keys, and [AiKeys.update] drops what doesn't fit, so this works out first which of the
     * incoming keys will be kept and returns that number, not the number in the file. Only the kept ones replace a locked copy that
     * couldn't be opened, so a key that doesn't fit never loses its held copy for nothing.
     */
    override fun import(part: JSONObject): Int {
        val a = part.optJSONArray("list") ?: return 0
        val incoming = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { AiBackup.fromJson(it) } }
        if (incoming.isEmpty()) return 0
        val byId = incoming.associateBy { it.id }
        val merge: (List<AiBackup>) -> List<AiBackup> = { cur ->
            cur.map { byId[it.id] ?: it } + incoming.filter { n -> cur.none { it.id == n.id } }
        }
        val fits = merge(AiKeys.current()).take(AiKeys.MAX).map { it.id }.toSet()
        val kept = incoming.filter { it.id in fits }
        // A locked copy of the same key that couldn't be opened is replaced by the restored one.
        kept.forEach { Secrets.fields.release("ai:" + it.id) }
        AiKeys.update(merge)
        return kept.size
    }
}

/** The UniFi Protect API key. */
private object ProtectKeySource : KeySource {
    override val id = "protect"

    override fun export(): KeyPart? {
        val k = ProtectPrefs.config.value.apiKey
        return if (k.isBlank()) null else KeyPart(JSONObject().put("apiKey", k), 1)
    }

    override fun import(part: JSONObject): Int {
        val k = part.optString("apiKey")
        if (k.isBlank()) return 0
        ProtectPrefs.update { it.copy(apiKey = k) }
        return 1
    }
}

/**
 * Backing up and restoring API keys with a passphrase (see [KeyVaultCrypto]), so they survive an uninstall or a new tablet.
 * The keys are kept locked on the tablet by the Android Keystore ([Secrets]), but that key goes when the app is removed.
 *
 * Not included: the other logins CamDeck keeps locked with their own keys (lights, CD ripper, music shares, Immich).
 * Camera logins are in the normal settings backup.
 */
object KeyVault {
    val sources: List<KeySource> = listOf(SettingsKeySource, AiBackupKeySource, ProtectKeySource)

    /** How many keys a backup would hold now (never the keys themselves). */
    fun count(): Int = sources.sumOf { s -> try { s.export()?.count ?: 0 } catch (_: Exception) { 0 } }

    /** The text to lock into the file, or null when there are no keys. A source that fails makes this throw, so a backup is never silently incomplete. */
    fun payload(now: Long = System.currentTimeMillis()): String? {
        val parts = LinkedHashMap<String, JSONObject>()
        sources.forEach { s -> s.export()?.let { parts[s.id] = it.json } }
        return if (parts.isEmpty()) null else KeyVaultPayload.build(parts, now)
    }

    /** Puts the keys back. Returns how many were restored, or -1 when [payload] isn't a key backup. */
    fun restore(payload: String): Int {
        val parts = KeyVaultPayload.parse(payload) ?: return -1
        var n = 0
        sources.forEach { s -> parts[s.id]?.let { p -> n += s.import(p) } }
        return n
    }

    /**
     * Drops the locked keys that couldn't be unlocked (the "Forget them" button) and saves everything again without them.
     * Until then they are kept as they were, so a start-up hiccup can't lose a key.
     */
    fun discardUnreadable() {
        Secrets.fields.discardHeld()
        try { Prefs.resave() } catch (_: Exception) { }
        try { AiKeys.update { it } } catch (_: Exception) { }
        try { ProtectPrefs.update { it } } catch (_: Exception) { }
    }
}
