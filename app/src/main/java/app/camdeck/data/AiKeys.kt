package app.camdeck.data

import android.os.SystemClock
import app.camdeck.AppState
import app.camdeck.util.EventLog
import app.camdeck.util.HttpException
import app.camdeck.util.Opened
import app.camdeck.util.SecretCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A backup AI key: tried, in list order, when the main service (Settings -> AI & API keys) fails.
 * It can be a second key for the same service or a different service with its own model.
 */
data class AiBackup(
    val id: String = UUID.randomUUID().toString(),
    val provider: VisionProvider = VisionProvider.OPENROUTER,
    val model: String = "",          // blank = the service's default model
    val key: String = "",
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("provider", provider.name).put("model", model).put("key", key).put("enabled", enabled)

    /** Never includes the key, so a backup can't end up in a log line by accident. */
    override fun toString(): String = "AiBackup(${provider.name}, ${model.ifBlank { "default model" }}, enabled=$enabled)"

    companion object {
        fun fromJson(o: JSONObject): AiBackup? {
            val key = o.optString("key").trim()
            if (key.isEmpty()) return null
            return AiBackup(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                provider = enumOr(o.optString("provider"), VisionProvider.OPENROUTER),
                model = o.optString("model").trim(),
                key = key,
                enabled = o.optBoolean("enabled", true),
            )
        }
    }
}

/** One way to reach an AI service: which service, which model, which key. [name] is "Main" or "Backup 2". */
data class AiRoute(val name: String, val provider: VisionProvider, val model: String, val key: String) {
    /** The model actually sent. A Gemini name copied as "models/gemini-..." works too. */
    val modelOrDefault: String get() = model.trim().removePrefix("models/").ifBlank { provider.defaultModel }

    /** The settings with this service, model and key filled in, for the request code. */
    fun applyTo(s: AppSettings): AppSettings = s.copy(visionProvider = provider, visionModel = model, visionKey = key)

    /** Identifies the key for rest periods without keeping the key itself as a map key. */
    internal val tag: String get() = provider.name + ":" + AiKeys.fingerprint(key)

    /** Never includes the key. */
    override fun toString(): String = "$name (${provider.label}, $modelOrDefault)"
}

/**
 * Backup AI keys and the order they are tried in.
 *
 * Kept in the app's private storage next to the main settings, but never in the settings JSON, so
 * they can't end up in an automatic backup file, a copy-and-paste export or the log. Each key is saved locked with the
 * Android Keystore (see [Secrets] and docs/secrets.md) and plain in memory; a plain key saved by an older version is locked the
 * first time this version starts. A key that can't be unlocked (the key store isn't ready yet, a reinstall, another tablet) is
 * left out of the list, but its whole entry is held ("ai:<id>") and written back unchanged on every save, so it isn't lost;
 * the original text is also kept once as "ai_backups_locked", and Settings says so.
 *
 * A saved list that can't be read at all (review AK-1): before, it came back as an empty list, and the next change in Settings
 * saved that empty list over it, so every backup key was lost. Now the unreadable text is first copied to "ai_backups_corrupt"
 * (kept, never overwritten by a later failure) and the event log says so, before anything else can be saved.
 *
 * When a key fails in a way that won't fix itself in seconds (out of credits, quota used up, key
 * refused), it "rests" for a while: later requests go straight to the next key instead of waiting
 * for the same failure again. The last key in the list is always tried, rest or not.
 */
object AiKeys {
    const val MAX = 6
    private const val CACHE = "ai_backups"
    private const val CORRUPT = "ai_backups_corrupt"

    private val _backups = MutableStateFlow<List<AiBackup>>(emptyList())
    @Volatile private var loaded = false

    val backups: StateFlow<List<AiBackup>>
        get() {
            ensureLoaded()
            return _backups
        }

    private fun ensureLoaded() {
        if (loaded || !Prefs.ready) return
        synchronized(this) {
            if (loaded) return
            val raw = try { Prefs.getCache(CACHE) } catch (_: Exception) { null } ?: "[]"
            _backups.value = try {
                val a = JSONArray(raw)
                var locked = 0
                var plain = false
                val list = ArrayList<AiBackup>()
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").ifBlank { "#$i" }
                    val k = o.optString("key", "")
                    if (k.isNotEmpty() && !SecretCodec.isSealed(k)) plain = true
                    when (val r = Secrets.fields.openValue(k)) {
                        is Opened.Value -> {
                            o.put("key", r.text)
                            Secrets.fields.release("ai:$id")
                            AiBackup.fromJson(o)?.let { list += it }
                        }
                        Opened.Unreadable -> {
                            // Kept as it was: written back with the others, never dropped.
                            Secrets.fields.hold("ai:$id", o.toString())
                            locked++
                        }
                    }
                }
                if (locked > 0) {
                    Prefs.putCache(CACHE + "_locked", raw)
                    EventLog.log("AI", "$locked backup key(s) couldn't be unlocked right now. They are kept as they are; a restart tries again. After a reinstall, restore your key backup in Settings \u2192 Backup.")
                }
                // An older version saved them as plain text: save them again, locked.
                if (plain) persist(list)
                list
            } catch (_: Exception) {
                keepCorrupt(raw)
                emptyList()
            }
            loaded = true
        }
    }

    /** AK-1: the unreadable list is copied aside (once; a later failure never replaces the first copy) before anything can be saved over it. */
    private fun keepCorrupt(raw: String) {
        try {
            if (Prefs.getCache(CORRUPT) == null) Prefs.putCache(CORRUPT, raw)
            EventLog.log("AI", "The saved backup AI keys couldn't be read. The original is kept as $CORRUPT; restore your key backup in Settings \u2192 Backup to put them back.")
        } catch (_: Exception) {
        }
    }

    /** Saves [list] with every key locked, plus the entries that couldn't be unlocked, exactly as they were. */
    private fun persist(list: List<AiBackup>) {
        val a = JSONArray()
        list.forEach { a.put(Secrets.fields.sealIn(it.toJson(), "key")) }
        for (p in Secrets.fields.heldPaths("ai:")) {
            val t = Secrets.fields.heldText(p) ?: continue
            try {
                a.put(JSONObject(t))
            } catch (_: Exception) {
            }
        }
        Prefs.putCache(CACHE, a.toString())
    }

    fun current(): List<AiBackup> {
        ensureLoaded()
        return _backups.value
    }

    @Synchronized
    fun update(transform: (List<AiBackup>) -> List<AiBackup>) {
        ensureLoaded()
        val next = transform(_backups.value).filter { it.key.isNotBlank() }.take(MAX)
        _backups.value = next
        persist(next)
        AppState.touch()
    }

    fun save(b: AiBackup) = update { l -> if (l.any { it.id == b.id }) l.map { if (it.id == b.id) b else it } else l + b }

    fun remove(id: String) = update { l -> l.filterNot { it.id == id } }

    fun move(id: String, delta: Int) = update { l ->
        val i = l.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in l.indices) l else l.toMutableList().apply { add(j, removeAt(i)) }
    }

    /** Main first (when it has a key), then every switched-on backup, without exact duplicates. */
    fun routes(s: AppSettings): List<AiRoute> {
        val out = mutableListOf<AiRoute>()
        if (s.visionKey.isNotBlank()) out += AiRoute("Main", s.visionProvider, s.visionModel, s.visionKey.trim())
        current().forEachIndexed { i, b ->
            if (b.enabled && b.key.isNotBlank()) out += AiRoute("Backup ${i + 1}", b.provider, b.model, b.key.trim())
        }
        return out.distinctBy { Triple(it.provider, it.key, it.modelOrDefault) }
    }

    fun hasAny(s: AppSettings): Boolean = routes(s).isNotEmpty()

    /** Every key in use, so error messages and log lines can be scrubbed of all of them. */
    fun secrets(s: AppSettings): List<String> =
        (listOf(s.visionKey) + current().map { it.key }).map { it.trim() }.filter { it.length >= 6 }.distinct()

    fun scrub(text: String, s: AppSettings): String = secrets(s).fold(text) { acc, k -> acc.replace(k, "***") }

    /** "sk-\u2026a1b2": enough to tell keys apart, never enough to use one. */
    fun mask(key: String): String {
        val k = key.trim()
        return if (k.length <= 10) "\u2022\u2022\u2022\u2022" else k.take(3) + "\u2026" + k.takeLast(4)
    }

    internal fun fingerprint(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.trim().toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it.toInt() and 255) }

    // ------------------------------------------------------------ rest periods

    private data class Rest(val until: Long, val why: String)

    private val rests = ConcurrentHashMap<String, Rest>()
    private val _restTick = MutableStateFlow(0)
    /** Changes whenever a key starts or stops resting, so Settings can redraw. */
    val restTick: StateFlow<Int> = _restTick

    /** Why [r] is resting and for how long, or null when it can be used. */
    fun restingFor(r: AiRoute): String? {
        val x = rests[r.tag] ?: return null
        val left = x.until - SystemClock.elapsedRealtime()
        if (left <= 0) {
            rests.remove(r.tag)
            return null
        }
        return "${x.why}, ${formatLeft(left)} left"
    }

    fun anyResting(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return rests.values.any { it.until > now }
    }

    fun markOk(r: AiRoute) {
        if (rests.remove(r.tag) != null) _restTick.value++
    }

    fun markFailed(r: AiRoute, e: Throwable) {
        val (ms, why) = restFor(e) ?: return
        rests[r.tag] = Rest(SystemClock.elapsedRealtime() + ms, why)
        _restTick.value++
        EventLog.log("AI", "$r rests for ${formatLeft(ms)}: $why")
    }

    fun clearRests() {
        rests.clear()
        _restTick.value++
        EventLog.log("AI", "All keys can be used again (rest periods cleared)")
    }

    private fun mentionsQuota(e: HttpException): Boolean =
        listOf("quota", "insufficient", "exhaust", "billing", "credit").any { w ->
            e.reason.contains(w, ignoreCase = true) || e.body.contains(w, ignoreCase = true)
        }

    /** How long a key rests after [e], and why. Null: no rest (the next request may well work). */
    private fun restFor(e: Throwable): Pair<Long, String>? {
        if (e !is HttpException) return null
        return when {
            e.code == 402 -> 6 * 3600_000L to "out of credits"
            e.code == 429 && mentionsQuota(e) -> 3600_000L to "quota used up"
            e.code == 429 -> 2 * 60_000L to "too many requests"
            e.code == 401 || e.code == 403 -> 30 * 60_000L to "key refused"
            e.code == 400 && e.reason.contains("key", ignoreCase = true) -> 30 * 60_000L to "key refused"
            e.code >= 500 -> 60_000L to "server problem"
            else -> null
        }
    }

    private fun formatLeft(ms: Long): String {
        val min = (ms + 59_999) / 60_000
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
    }
}

/**
 * Invitation-scan limits (Settings -> AI & API keys -> Limits). A scan counts once when an AI
 * service answered it, even if it needed a backup. A scan is reserved before anything is sent, so
 * two quick scans can't both slip past the limit, and given back if no service answered.
 */
object AiUsage {
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick

    private fun today() = LocalDate.now().toString()
    private fun month() = YearMonth.now().toString()

    @Synchronized
    fun scansToday(): Int =
        if (Prefs.getCache("ai_scan_day") == today()) Prefs.getCache("ai_scan_day_n")?.toIntOrNull() ?: 0 else 0

    @Synchronized
    fun scansThisMonth(): Int =
        if (Prefs.getCache("ai_scan_month") == month()) Prefs.getCache("ai_scan_month_n")?.toIntOrNull() ?: 0 else 0

    /** Why a new scan isn't allowed right now, or null when it is. */
    @Synchronized
    fun blockedReason(): String? {
        val x = ExtraPrefs.current
        val d = x.inviteDailyLimit
        val m = x.inviteMonthlyLimit
        if (d > 0 && scansToday() >= d) {
            return "Today's limit of $d invitation scan(s) is used up. It resets at midnight, or change it in Settings \u2192 AI & API keys."
        }
        if (m > 0 && scansThisMonth() >= m) {
            return "This month's limit of $m invitation scan(s) is used up. Change it in Settings \u2192 AI & API keys."
        }
        return null
    }

    /** Takes one scan from the limits. Returns why it isn't allowed, or null when it was taken. */
    @Synchronized
    fun reserve(): String? {
        blockedReason()?.let { return it }
        add(1)
        return null
    }

    /** Gives back a reserved scan that no AI service answered. */
    @Synchronized
    fun refund() = add(-1)

    @Synchronized
    fun resetToday() {
        Prefs.putCache("ai_scan_day", today())
        Prefs.putCache("ai_scan_day_n", "0")
        _tick.value++
        EventLog.log("AI", "Today's scan count reset from Settings")
    }

    @Synchronized
    fun resetMonth() {
        Prefs.putCache("ai_scan_month", month())
        Prefs.putCache("ai_scan_month_n", "0")
        _tick.value++
        EventLog.log("AI", "This month's scan count reset from Settings")
    }

    private fun add(n: Int) {
        val d = (scansToday() + n).coerceAtLeast(0)
        val m = (scansThisMonth() + n).coerceAtLeast(0)
        Prefs.putCache("ai_scan_day", today())
        Prefs.putCache("ai_scan_day_n", d.toString())
        Prefs.putCache("ai_scan_month", month())
        Prefs.putCache("ai_scan_month_n", m.toString())
        _tick.value++
    }
}
