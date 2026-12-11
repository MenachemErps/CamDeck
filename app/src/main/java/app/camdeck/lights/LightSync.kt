package app.camdeck.lights

import android.content.Context
import android.util.Base64
import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** One weekly schedule rule: on the day in [dayBit] (Sunday = 1, Monday = 2, ... Saturday = 64) at [minute] of the day. */
data class RuleSig(val dayBit: Int, val minute: Int, val on: Boolean, val brightness: Int)

data class DeviceReport(
    val deviceId: String,
    val ok: Boolean,
    val message: String,
    val planned: List<String> = emptyList(),
    /** Things worth knowing that don't make the switch unsafe (for example "on/off only"). */
    val notes: List<String> = emptyList(),
    val used: Int = 0,
    val max: Int = 0,
    val unreachable: Boolean = false,
    val stoppedForLock: Boolean = false,
)

data class SyncReport(
    val at: Long,
    val ok: Boolean,
    val summary: String,
    val devices: Map<String, DeviceReport> = emptyMap(),
    /** True when every switch was actually read back and compared (not "off" or "resting"). */
    val real: Boolean = false,
    val notes: List<String> = emptyList(),
)

private class Abort(message: String, val lock: Boolean) : Exception(message)

/**
 * Keeps the schedules on the switches matching the plan.
 *
 * In rules mode ([LightStore.rulesMode], the default) the work is done by [RuleSync] on the legacy (port 9999) switches; everything
 * below is the older AES path, used only when rules mode is off, and only for switches that are not marked [LightDevice.legacy]
 * (a port-9999 switch can't speak this protocol, so trying it would only fail and set off a network search).
 *
 * How rules live on a switch: these switches keep weekly rules ("every Friday at 9:30 pm") and
 * one-time rules ("next time it is 9:30 pm"); the date fields in a rule are ignored by the device
 * (documented by the tapo project, checked on a P110). So CamDeck keeps, on each switch, exactly
 * the events of the coming 7 days as weekly rules:
 *  - Shabbos: the rules repeat every week by themselves. CamDeck refreshes the times each week as
 *    sunset moves; if the tablet is off, last week's times keep running (a minute or two off).
 *  - Yom Tov: its rules are written in the week before and removed after it. If the tablet is off
 *    for the whole week after Yom Tov, a weekday Yom Tov's rules run again the next week on that
 *    weekday; the screen says so whenever Yom Tov rules are on the switches.
 *
 * Safety rules for writing:
 *  - new rules are added and only then are old ones removed, so a failed run never leaves a switch
 *    with fewer working rules than before (when a switch is nearly full, the few old rules that
 *    must make room are put back if adding fails);
 *  - a change whose answer is lost is never blindly repeated: the switch is read back first;
 *  - nothing is written from an hour before candle lighting until after Shabbos / Yom Tov, checked
 *    again before every single change;
 *  - after writing, every rule is read back and compared field by field, and anything that doesn't
 *    match, a switch whose schedules are switched off, or a switch whose clock is wrong, counts as
 *    "needs attention", not "checked";
 *  - only rules CamDeck wrote are ever changed or removed.
 */
object LightSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val clients = HashMap<String, TpLinkClient>()
    private val _report = MutableStateFlow<SyncReport?>(null)
    val report: StateFlow<SyncReport?> = _report
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _testResult = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The outcome of each switch's schedule test, by device id. */
    val testResult: StateFlow<Map<String, String>> = _testResult
    @Volatile private var started = false

    /** After this long without a full check, the home tile warns. */
    const val STALE_MS = 8 * 3600_000L
    private const val DEVICE_BUDGET_MS = 120_000L

    const val NO_BRIGHTNESS = "This switch keeps only on/off in its schedules, so \"on\" steps turn it on at its last brightness."

    fun start(context: Context) {
        LightStore.init(context)
        if (started) return
        started = true
        scope.launch {
            delay(30_000)
            while (true) {
                try {
                    cleanupTestRules()
                } catch (e: Throwable) {
                    EventLog.log("Lights", "Test cleanup failed: ${e.javaClass.simpleName}")
                }
                try {
                    runOnce()
                } catch (e: Throwable) {
                    EventLog.log("Lights", "Sync failed: ${e.javaClass.simpleName} ${e.message}")
                }
                val asked = withTimeoutOrNull(3 * 3600_000L) { trigger.receive() }
                if (asked != null) delay(4_000) // let a burst of edits settle
            }
        }
    }

    /** Push soon (a few seconds after the last change). */
    fun requestSync() {
        trigger.trySend(Unit)
    }

    fun launch(block: suspend () -> Unit): Job = scope.launch { block() }

    fun planner(): LightPlanner {
        val s = Prefs.current
        return LightPlanner(s.weatherLat, s.weatherLon, s.candleMinutes)
    }

    // ------------------------------------------------------------------ the sync

    suspend fun runOnce(): SyncReport = mutex.withLock {
        _busy.value = true
        try {
            val r = withContext(Dispatchers.IO) { doSync() }
            _report.value = r
            LightStore.saveLast(r.summary, r.ok, r.at)
            if (r.real) {
                LightStore.saveReal(r.summary, r.ok, r.at)
                LightStore.appendLog(r.summary)
                r.devices.values.filter { !it.ok }.forEach { d ->
                    val name = LightStore.config.value.devices.firstOrNull { it.id == d.deviceId }?.name ?: d.deviceId
                    LightStore.appendLog("  $name: ${d.message}")
                }
            }
            r
        } finally {
            _busy.value = false
        }
    }

    private fun doSync(): SyncReport {
        val cfg = LightStore.config.value
        val now = System.currentTimeMillis()
        if (!cfg.enabled) {
            RuleSync.cancelPresets()
            return SyncReport(now, true, "Off. CamDeck isn't changing the switches (whatever it wrote before stays on them).")
        }
        if (cfg.devices.isEmpty()) return SyncReport(now, false, "No switches added yet.")
        if (LightStore.rulesMode.value) {
            val p = planner()
            if (p.locked(LocalDateTime.now())) {
                RuleSync.ensurePresets(cfg, p)
                return SyncReport(
                    now, LightStore.realOk(),
                    "Resting over Shabbos / Yom Tov: nothing is written to the switches until it's over.",
                    _report.value?.devices ?: emptyMap()
                )
            }
            return RuleSync.run(cfg, p)
        }
        val kasa = cfg.devices.filter { !it.legacy }
        if (kasa.isEmpty()) {
            return SyncReport(now, false, "No Kasa-account switches added yet. Port-9999 switches are used only with Rules turned on.")
        }
        when (LightStore.passwordState()) {
            PasswordState.NONE -> return SyncReport(now, false, "Enter the Kasa email and password first.")
            PasswordState.UNREADABLE -> return SyncReport(
                now, false, "The saved Kasa password can't be read on this tablet any more (for example after a restore). Enter it again."
            )
            PasswordState.OK -> Unit
        }
        if (cfg.email.isBlank()) return SyncReport(now, false, "Enter the Kasa email first.")
        val pw = LightStore.password()
        val planner = planner()
        if (!planner.hasLocation && cfg.steps.any { it.anchor != Anchor.CLOCK }) {
            return SyncReport(now, false, "Set your town in Settings \u2192 Weather, so CamDeck can work out the zmanim.")
        }
        val ldt = LocalDateTime.now()
        if (planner.locked(ldt)) {
            return SyncReport(
                now, LightStore.realOk(),
                "Resting over Shabbos / Yom Tov: nothing is written to the switches until it's over.",
                _report.value?.devices ?: emptyMap()
            )
        }
        val plan = planner.plan(cfg.copy(devices = kasa), ldt, ldt.plusDays(7))
        val reports = LinkedHashMap<String, DeviceReport>()
        var stopped = false
        var scanned = false
        for (dev0 in kasa) {
            if (stopped || planner.locked(LocalDateTime.now())) {
                stopped = true
                reports[dev0.id] = DeviceReport(dev0.id, false, "Not written: Shabbos / Yom Tov is about to start.")
                continue
            }
            var dev = dev0
            val evs = plan.events.filter { it.deviceId == dev.id }
            val cfl = plan.conflicts.filter { it.deviceId == dev.id }
            var r = syncDevice(dev, cfg.email, pw, evs, cfl, planner)
            // The switch didn't answer: maybe its IP changed. Look it up by its MAC once per run.
            if (r.unreachable && !scanned) {
                scanned = true
                val moved = try { refind(cfg.email, pw) } catch (_: Exception) { emptyMap() }
                moved[dev.id]?.let { ip ->
                    if (ip != dev.ip) {
                        LightStore.update { c -> c.copy(devices = c.devices.map { if (it.id == dev.id) it.copy(ip = ip) else it }) }
                        LightStore.appendLog("${dev.name} moved to $ip")
                        dev = dev.copy(ip = ip)
                        r = syncDevice(dev, cfg.email, pw, evs, cfl, planner)
                    }
                }
            }
            if (r.stoppedForLock) stopped = true
            reports[dev.id] = r
        }
        val notes = ArrayList<String>()
        plan.invalid.forEach { notes += it }
        if (plan.events.any { it.occasion != Occasion.SHABBOS }) {
            notes += "Yom Tov rules are on the switches. They're removed after Yom Tov; if this tablet is off for the whole week after, they'd run again on the same weekday."
        }
        val bad = reports.values.count { !it.ok }
        val at = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US).format(LocalDateTime.now())
        val summary = if (bad == 0 && plan.invalid.isEmpty()) {
            "Checked \u2713 $at: every rule for the next 7 days was read back from all ${reports.size} switches and matches the plan."
        } else if (bad == 0) {
            "Checked $at, but some steps can't be used (see below)."
        } else {
            "$bad of ${reports.size} switches need attention ($at)."
        }
        EventLog.log("Lights", summary)
        return SyncReport(System.currentTimeMillis(), bad == 0 && plan.invalid.isEmpty(), summary, reports, real = true, notes = notes)
    }

    private fun syncDevice(
        dev: LightDevice,
        email: String,
        pw: String,
        events: List<PlannedEvent>,
        conflicts: List<PlanConflict>,
        planner: LightPlanner,
    ): DeviceReport {
        val t0 = System.currentTimeMillis()
        fun guard() {
            if (planner.locked(LocalDateTime.now())) throw Abort("Stopped: Shabbos / Yom Tov is about to start. Nothing more was written.", lock = true)
            if (System.currentTimeMillis() - t0 > DEVICE_BUDGET_MS) throw Abort("Took too long; it will be tried again.", lock = false)
        }
        val want = LinkedHashMap<RuleSig, PlannedEvent>()
        for (e in events) want.putIfAbsent(sigOf(e), e)
        val planned = want.values.map { describe(it) }
        if (conflicts.isNotEmpty()) {
            return DeviceReport(
                dev.id, false,
                "The plan gives this switch two different orders at the same minute. Nothing was changed on it; fix the plan.",
                planned, conflicts.map { it.text }
            )
        }
        return try {
            val c = client(dev.ip, email, pw)
            val problems = ArrayList<String>()
            val notes = ArrayList<String>()
            clockProblem(c)?.let { problems += it }
            var rules = readRules(c)
            rules = removeExpiredTests(c, dev, rules)
            val known = rules.rules.map { it.optString("id") }.filter { it.isNotBlank() }.toMutableSet()
            var owned: Set<String> = LightStore.owned(dev.id).intersect(known)
            LightStore.setOwned(dev.id, owned)

            val ours = rules.rules.filter { it.optString("id") in owned }
            val leftover = ours.toMutableList()
            val missing = ArrayList<RuleSig>()
            for (sig in want.keys) {
                val m = leftover.firstOrNull { matches(it, sig, LightStore.noBrightness(dev.id)) }
                if (m != null) leftover.remove(m) else missing += sig
            }
            val room = rules.max - rules.rules.size
            if (missing.isNotEmpty() || leftover.isNotEmpty()) {
                fun addAll() {
                    for (sig in missing) {
                        guard()
                        val id = addRuleSafe(c, dev, sig, once = false, known = known)
                        known += id
                        owned = owned + id
                        LightStore.setOwned(dev.id, owned)
                    }
                }
                if (missing.size <= room) {
                    // Normal case: add first, then remove what's no longer wanted.
                    addAll()
                    if (leftover.isNotEmpty()) {
                        guard()
                        val ids = leftover.map { it.optString("id") }
                        removeIds(c, ids)
                        owned = owned - ids.toSet()
                        LightStore.setOwned(dev.id, owned)
                    }
                } else {
                    // Nearly full: only as many old rules as needed make room first, and they go
                    // back on if adding fails.
                    val need = missing.size - room
                    if (leftover.size < need) {
                        return DeviceReport(
                            dev.id, false,
                            "Not enough room: this switch holds ${rules.max} schedules and would need ${rules.rules.size - leftover.size + missing.size}. " +
                                "Delete some schedules in the Kasa app. Nothing was changed.",
                            planned, emptyList(), rules.rules.size, rules.max
                        )
                    }
                    val first = leftover.take(need)
                    guard()
                    val firstIds = first.map { it.optString("id") }
                    removeIds(c, firstIds)
                    owned = owned - firstIds.toSet()
                    LightStore.setOwned(dev.id, owned)
                    try {
                        addAll()
                    } catch (e: Exception) {
                        for (r in first) {
                            try {
                                val s = sigOf(r) ?: continue
                                val id = addRuleSafe(c, dev, s, once = false, known = known)
                                known += id
                                owned = owned + id
                                LightStore.setOwned(dev.id, owned)
                            } catch (_: Exception) {
                            }
                        }
                        throw e
                    }
                    val rest = leftover.drop(need)
                    if (rest.isNotEmpty()) {
                        guard()
                        val ids = rest.map { it.optString("id") }
                        removeIds(c, ids)
                        owned = owned - ids.toSet()
                        LightStore.setOwned(dev.id, owned)
                    }
                }
            }

            // Read everything back and compare it with the plan, field by field.
            val check = readRules(c)
            val ids = check.rules.map { it.optString("id") }.toSet()
            owned = owned.intersect(ids)
            LightStore.setOwned(dev.id, owned)
            val noBri = LightStore.noBrightness(dev.id)
            val mine = check.rules.filter { it.optString("id") in owned }
            val notFound = want.keys.filter { sig -> mine.none { matches(it, sig, noBri) } }
            val extra = mine.filter { r -> want.keys.none { matches(r, it, noBri) } }
            if (!check.enabled && want.isNotEmpty()) {
                problems += "Schedules are switched off on this switch, so none of its rules will run. Turn Schedule on for it in the Kasa app."
            }
            if (notFound.isNotEmpty()) problems += "${notFound.size} rule(s) didn't read back from the switch the way they were written."
            if (extra.isNotEmpty()) problems += "${extra.size} old CamDeck rule(s) are still on the switch and couldn't be removed."
            if (noBri && want.keys.any { it.on && it.brightness in 1..99 }) notes += NO_BRIGHTNESS
            val ok = problems.isEmpty()
            val msg = when {
                !ok -> problems.joinToString(" ")
                want.isEmpty() -> "Nothing planned for it in the next 7 days; checked."
                else -> "\u2713 ${want.size} rule(s) on the switch, read back and matching."
            }
            DeviceReport(dev.id, ok, msg, planned, notes, check.rules.size, check.max)
        } catch (a: Abort) {
            DeviceReport(dev.id, false, a.message ?: "Stopped.", planned, stoppedForLock = a.lock)
        } catch (e: TpLinkException) {
            val gone = e.code == TpLinkClient.ERR_HTTP
            DeviceReport(dev.id, false, if (gone) "Couldn't reach it at ${dev.ip}." else (e.message ?: "Error"), planned, unreachable = gone)
        } catch (e: Exception) {
            DeviceReport(dev.id, false, "Couldn't reach it at ${dev.ip}: ${e.message ?: e.javaClass.simpleName}", planned, unreachable = true)
        }
    }

    // ------------------------------------------------------------------ rules on the switch

    private data class DeviceRules(val rules: List<JSONObject>, val max: Int, val enabled: Boolean)

    private fun readRules(c: TpLinkClient): DeviceRules {
        val all = ArrayList<JSONObject>()
        var max = 32
        var enabled = false
        var start = 0
        for (guard in 0 until 10) {
            val r = c.call("get_schedule_rules", JSONObject().put("start_index", start))
            max = r.optInt("schedule_rule_max_count", max)
            enabled = r.optBoolean("enable", false)
            val list = r.optJSONArray("rule_list") ?: JSONArray()
            for (i in 0 until list.length()) list.optJSONObject(i)?.let { all += it }
            val sum = r.optInt("sum", all.size)
            if (list.length() == 0 || all.size >= sum) break
            start = all.size
        }
        return DeviceRules(all, max, enabled)
    }

    private fun ruleJson(sig: RuleSig, once: Boolean): JSONObject {
        val ds = JSONObject().put("on", sig.on)
        if (sig.on && sig.brightness in 1..100) ds.put("brightness", sig.brightness)
        return JSONObject()
            .put("enable", true)
            .put("year", 1970).put("month", 1).put("day", 1)
            .put("time_offset", 0)
            .put("week_day", if (once) 0 else sig.dayBit)
            .put("s_min", sig.minute)
            .put("e_min", 0)
            .put("s_type", "normal")
            .put("e_type", "normal")
            .put("e_action", "none")
            .put("mode", if (once) "once" else "repeat")
            .put("desired_states", ds)
    }

    /**
     * Adds one rule and returns the id the switch gave it. Never repeats a change blindly: when the
     * answer is lost (or has no id), the switch is read back and a new rule matching [sig] that
     * wasn't there before ([known]) is taken as the one just added; if there is none, it wasn't
     * added. A switch that refuses a brightness in a schedule is remembered as on/off only.
     */
    private fun addRuleSafe(c: TpLinkClient, dev: LightDevice, sig: RuleSig, once: Boolean, known: Set<String>): String {
        fun reconcile(s: RuleSig): String? {
            val found = readRules(c).rules.filter { r ->
                val id = r.optString("id")
                id.isNotBlank() && id !in known && looseMatch(r, s, once)
            }
            if (found.isEmpty()) return null
            if (found.size > 1) {
                // The same rule ended up on the switch twice: keep one.
                try { removeIds(c, found.drop(1).map { it.optString("id") }) } catch (_: Exception) {}
            }
            return found.first().optString("id")
        }
        fun attempt(s: RuleSig): String {
            val r = try {
                c.call("add_schedule_rule", ruleJson(s, once), retry = false)
            } catch (e: TpLinkException) {
                if (e.code == TpLinkClient.ERR_AMBIGUOUS) {
                    return reconcile(s) ?: throw TpLinkException("A rule may not have been saved (no answer from the switch).", TpLinkClient.ERR_HTTP)
                }
                throw e
            }
            val id = r.optString("id")
            if (id.isNotBlank()) return id
            return reconcile(s) ?: throw TpLinkException("The switch didn't say which rule it saved.")
        }
        return try {
            attempt(sig)
        } catch (e: TpLinkException) {
            if (e.code == -1008 && sig.on && sig.brightness > 0) {
                LightStore.setNoBrightness(dev.id, true)
                attempt(sig.copy(brightness = 0))
            } else {
                throw e
            }
        }
    }

    /** Removes rules. A lost answer is left to the read-back that follows. */
    private fun removeIds(c: TpLinkClient, ids: List<String>) {
        if (ids.isEmpty()) return
        val list = JSONArray()
        ids.forEach { list.put(JSONObject().put("id", it)) }
        try {
            c.call("remove_schedule_rules", JSONObject().put("remove_all", false).put("rule_list", list), retry = false)
        } catch (e: TpLinkException) {
            if (e.code != TpLinkClient.ERR_AMBIGUOUS) throw e
        }
    }

    /** Test rules from a test whose time has passed (or that the app didn't live to clean up) go. */
    private fun removeExpiredTests(c: TpLinkClient, dev: LightDevice, rules: DeviceRules): DeviceRules {
        val tests = LightStore.testIds(dev.id)
        if (tests.isEmpty() || System.currentTimeMillis() < LightStore.testUntil(dev.id)) return rules
        val present = rules.rules.map { it.optString("id") }.toSet()
        val gone = tests.filter { it in present }
        if (gone.isEmpty()) {
            LightStore.setTestIds(dev.id, emptySet())
            return rules
        }
        removeIds(c, gone)
        val after = readRules(c)
        val left = after.rules.map { it.optString("id") }.toSet()
        LightStore.setTestIds(dev.id, tests.filter { it in left }.toSet())
        return after
    }

    /** Runs on its own (also when the feature is off) so old test rules never stay behind. */
    private suspend fun cleanupTestRules() {
        if (!LightStore.anyTestRules()) return
        val cfg = LightStore.config.value
        if (cfg.email.isBlank() || !LightStore.hasPassword()) return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                for (dev in cfg.devices.filter { !it.legacy }) {
                    if (LightStore.testIds(dev.id).isEmpty() || System.currentTimeMillis() < LightStore.testUntil(dev.id)) continue
                    try {
                        val c = client(dev.ip, cfg.email, LightStore.password())
                        removeExpiredTests(c, dev, readRules(c))
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun sigOf(e: PlannedEvent): RuleSig =
        RuleSig(dayBit(e.at.dayOfWeek), e.at.hour * 60 + e.at.minute, e.on, if (e.on) e.brightness else 0)

    /** A weekly clock-time rule as a [RuleSig], or null for anything else (sunset rules, one-time rules). */
    private fun sigOf(o: JSONObject): RuleSig? {
        if (o.optString("mode") != "repeat" || o.optString("s_type", "normal") != "normal") return null
        val ds = o.optJSONObject("desired_states")
        val on = if (ds != null && ds.has("on")) ds.optBoolean("on") else o.optString("s_action") == "on"
        return RuleSig(o.optInt("week_day"), o.optInt("s_min"), on, if (on) ds?.optInt("brightness", 0) ?: 0 else 0)
    }

    /**
     * Strict comparison of a rule on the switch with a wanted rule: enabled, weekly, same day, same
     * minute, same on/off, and the same brightness (a missing brightness only counts as a match on a
     * switch already known to keep on/off only).
     */
    private fun matches(r: JSONObject, want: RuleSig, noBri: Boolean): Boolean {
        if (!r.optBoolean("enable", false)) return false
        val s = sigOf(r) ?: return false
        if (s.dayBit != want.dayBit || s.minute != want.minute || s.on != want.on) return false
        if (!want.on || want.brightness !in 1..100) return true
        if (s.brightness == want.brightness) return true
        return noBri && s.brightness == 0
    }

    /** Used only to recognise a rule just added (weekly or one-time). */
    private fun looseMatch(r: JSONObject, want: RuleSig, once: Boolean): Boolean {
        if (r.optString("mode") != (if (once) "once" else "repeat")) return false
        if (r.optInt("s_min") != want.minute) return false
        if (!once && r.optInt("week_day") != want.dayBit) return false
        val ds = r.optJSONObject("desired_states")
        val on = if (ds != null && ds.has("on")) ds.optBoolean("on") else r.optString("s_action") == "on"
        return on == want.on
    }

    /** A problem with the switch's clock that would make its rules fire at the wrong time, or null. */
    private fun clockProblem(c: TpLinkClient): String? = try {
        val t = c.call("get_device_time")
        val ts = t.optLong("timestamp", 0L) * 1000L
        val drift = abs(ts - System.currentTimeMillis())
        // time_diff is the standard-time offset in minutes (no daylight saving), e.g. -300 for New York.
        val diff = if (t.has("time_diff")) t.optInt("time_diff") else null
        val tablet = TimeZone.getDefault().rawOffset / 60_000
        when {
            ts > 0 && drift > 3 * 60_000L -> "This switch's clock is ${drift / 60_000} min off, so its rules would fire at the wrong time. It sets its clock from the internet; check it's online."
            diff != null && diff != tablet -> "This switch is set to another time zone (${t.optString("region")}). Fix it in the Kasa app: Me \u2192 Settings \u2192 Location and Time."
            else -> null
        }
    } catch (_: Exception) {
        "Couldn't read this switch's clock, so its timing can't be checked."
    }

    // ------------------------------------------------------------------ connections, finding, testing

    private fun client(ip: String, email: String, pw: String): TpLinkClient {
        val key = "$ip|$email|${pw.hashCode()}"
        return synchronized(clients) { clients.getOrPut(key) { TpLinkClient(ip, email, pw) } }
    }

    private fun clientFor(dev: LightDevice): TpLinkClient {
        val cfg = LightStore.config.value
        when (LightStore.passwordState()) {
            PasswordState.NONE -> throw TpLinkException("Enter the Kasa email and password first.")
            PasswordState.UNREADABLE -> throw TpLinkException("The saved Kasa password can't be read on this tablet any more. Enter it again.")
            PasswordState.OK -> Unit
        }
        if (cfg.email.isBlank()) throw TpLinkException("Enter the Kasa email first.")
        return client(dev.ip, cfg.email, LightStore.password())
    }

    private fun nick(info: JSONObject): String {
        val raw = info.optString("nickname")
        return try {
            String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8).ifBlank { raw }
        } catch (_: Exception) {
            raw
        }
    }

    private fun deviceFrom(ip: String, info: JSONObject): LightDevice =
        LightDevice(
            id = info.optString("mac").ifBlank { ip },
            ip = ip,
            name = nick(info).ifBlank { ip },
            model = info.optString("model"),
        )

    /** Adds one switch by its IP address. */
    suspend fun probe(ip: String): LightDevice = withContext(Dispatchers.IO) {
        val cfg = LightStore.config.value
        if (cfg.email.isBlank() || !LightStore.hasPassword()) throw TpLinkException("Enter the Kasa email and password first.")
        deviceFrom(ip, client(ip, cfg.email, LightStore.password()).call("get_device_info"))
    }

    /**
     * Looks for Kasa / Tapo devices: every address in the chosen /24 network (see
     * [LightStore.scanSubnet]; the tablet's own when none is chosen) with port 80 open is asked what
     * it is. The password is only used with a device that first answers TP-Link's handshake.
     */
    suspend fun scan(progress: (String) -> Unit): List<LightDevice> = withContext(Dispatchers.IO) {
        val cfg = LightStore.config.value
        if (cfg.email.isBlank() || !LightStore.hasPassword()) throw TpLinkException("Enter the Kasa email and password first.")
        val found = scanFor(cfg.email, LightStore.password()) { msg -> progress(msg) }
        found.first.ifEmpty {
            if (found.second > 0) throw TpLinkException("Found ${found.second} TP-Link device(s), but they didn't accept the Kasa email or password.")
            emptyList()
        }
    }

    /** The first three numbers of the network this tablet is on ("192.168.1"), or null when it has none. */
    fun ownSubnet(): String? = subnetPrefix()

    private suspend fun scanFor(email: String, pw: String, progress: (String) -> Unit): Pair<List<LightDevice>, Int> = withContext(Dispatchers.IO) {
        val own = subnetPrefix()
        val prefix = LightStore.scanSubnet().ifBlank { own }
            ?: throw TpLinkException("The tablet doesn't seem to be on Wi-Fi. To search anyway, type the network the switches are on (for example 192.168.1.x).")
        // Another network is reached through the router, so its answers can take a little longer.
        val timeout = if (prefix == own) 400 else 800
        progress("Looking around $prefix.x \u2026")
        val gate = Semaphore(48)
        val open = (1..254).map { i ->
            async { gate.withPermit { val ip = "$prefix.$i"; if (portOpen(ip, timeout)) ip else null } }
        }.awaitAll().filterNotNull()
        progress("Asking ${open.size} devices on $prefix.x what they are \u2026")
        val gate2 = Semaphore(6)
        var loginRefused = 0
        val found = open.map { ip ->
            async {
                gate2.withPermit {
                    try {
                        deviceFrom(ip, client(ip, email, pw).call("get_device_info"))
                    } catch (e: TpLinkException) {
                        if (e.code == TpLinkClient.ERR_LOGIN) synchronized(this@LightSync) { loginRefused++ }
                        null
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()
        found to loginRefused
    }

    /** MAC -> current IP for the switches found on the network now (used when a switch moved). */
    private fun refind(email: String, pw: String): Map<String, String> = kotlinx.coroutines.runBlocking {
        scanFor(email, pw) { }.first.associate { it.id to it.ip }
    }

    private fun portOpen(ip: String, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, 80), timeoutMs) }
        true
    } catch (_: Exception) {
        false
    }

    private fun subnetPrefix(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress?.substringBeforeLast('.')
    } catch (_: Exception) {
        null
    }

    /** "Connected to Dining Middle (HS220 hardware 3.26, firmware 1.0.10, AES). It's off." */
    suspend fun connectTest(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val c = clientFor(dev)
        val info = c.call("get_device_info")
        val state = if (info.optBoolean("device_on")) "on at ${info.optInt("brightness")}%" else "off"
        val type = info.optString("type")
        buildString {
            append("Connected to ${nick(info).ifBlank { dev.name }} (${info.optString("model")} hardware ${info.optString("hw_ver")}, ")
            append("firmware ${info.optString("fw_ver").substringBefore(' ')}, ${c.protocol}). It's $state.")
            if (type.isNotBlank() && !type.startsWith("SMART.")) {
                append("\n\u26A0 This switch reports \"$type\", not the newer protocol CamDeck's schedules are built for. Don't rely on it.")
            }
        }
    }

    suspend fun setPower(dev: LightDevice, on: Boolean, brightness: Int): String = withContext(Dispatchers.IO) {
        val p = JSONObject().put("device_on", on)
        if (on) p.put("brightness", brightness.coerceIn(1, 100))
        clientFor(dev).call("set_device_info", p)
        if (on) "Turned on at ${brightness.coerceIn(1, 100)}%." else "Turned off."
    }

    /**
     * Read-only: what is on the switch now, every rule (CamDeck's and the Kasa app's), plus the raw
     * answers, so they can be compared with the Kasa app and saved as a reference.
     */
    suspend fun dump(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val c = clientFor(dev)
        val info = c.call("get_device_info")
        val time = try { c.call("get_device_time") } catch (e: Exception) { JSONObject().put("error", e.message) }
        val rules = readRules(c)
        val owned = LightStore.owned(dev.id)
        val tests = LightStore.testIds(dev.id)
        val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        buildString {
            append("${rules.rules.size} of ${rules.max} schedules used \u00B7 schedules ${if (rules.enabled) "ON" else "OFF"} on the switch\n")
            rules.rules.forEach { r ->
                val who = when (r.optString("id")) {
                    in owned -> "CamDeck"
                    in tests -> "CamDeck test"
                    else -> "Kasa app"
                }
                val m = r.optInt("s_min")
                val whenText = when (r.optString("s_type")) {
                    "sunrise" -> "sunrise ${r.optInt("time_offset")} min"
                    "sunset" -> "sunset ${r.optInt("time_offset")} min"
                    else -> "%d:%02d".format(m / 60, m % 60)
                }
                val wd = r.optInt("week_day")
                val dayText = if (r.optString("mode") == "once") "once" else days.indices.filter { wd and (1 shl it) != 0 }.joinToString(",") { days[it] }
                val ds = r.optJSONObject("desired_states")
                val act = if (ds?.optBoolean("on") == true || r.optString("s_action") == "on") {
                    "on" + (ds?.optInt("brightness", 0)?.takeIf { it > 0 }?.let { " $it%" } ?: "")
                } else "off"
                append("\u2022 $whenText $dayText \u2192 $act${if (r.optBoolean("enable", false)) "" else " (disabled)"}  [$who]\n")
            }
            val safeInfo = JSONObject(info.toString())
            listOf("ssid", "ip", "latitude", "longitude").forEach { safeInfo.remove(it) }
            append("\nRaw device info:\n").append(safeInfo.toString(2).replace("\\/", "/"))
            append("\n\nRaw device time:\n").append(time.toString(2))
            append("\n\nRaw schedule rules:\n")
            val a = JSONArray()
            rules.rules.forEach { a.put(it) }
            append(JSONObject().put("enable", rules.enabled).put("schedule_rule_max_count", rules.max).put("rule_list", a).toString(2))
        }
    }

    /**
     * Saves two one-time rules on the switch (on in about 2 minutes, off 2 minutes after), reads
     * them back, and checks about 90 seconds after the "off" time whether the switch ran them and
     * cleared them by itself. Left-over test rules are removed afterwards (also after a restart).
     */
    suspend fun scheduleTest(dev: LightDevice, brightness: Int): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (planner().locked(LocalDateTime.now())) throw TpLinkException("Not during Shabbos / Yom Tov or the hour before it.")
            val c = clientFor(dev)
            val before = readRules(c)
            if (before.max - before.rules.size < 2) throw TpLinkException("The switch has no room for 2 test rules (${before.rules.size} of ${before.max} used).")
            val known = before.rules.map { it.optString("id") }.toMutableSet()
            val now = LocalDateTime.now()
            val onAt = now.plusMinutes(2)
            val offAt = now.plusMinutes(4)
            val onSig = RuleSig(0, onAt.hour * 60 + onAt.minute, true, brightness.coerceIn(1, 100))
            val offSig = RuleSig(0, offAt.hour * 60 + offAt.minute, false, 0)
            LightStore.setTestUntil(dev.id, System.currentTimeMillis() + 8 * 60_000L)
            val onId = addRuleSafe(c, dev, onSig, once = true, known = known)
            known += onId
            LightStore.setTestIds(dev.id, LightStore.testIds(dev.id) + onId)
            val offId = addRuleSafe(c, dev, offSig, once = true, known = known)
            LightStore.setTestIds(dev.id, LightStore.testIds(dev.id) + offId)
            val back = readRules(c).rules.filter { it.optString("id") == onId || it.optString("id") == offId }
            fun ok(id: String, sig: RuleSig) = back.any { r ->
                r.optString("id") == id && r.optString("mode") == "once" && r.optInt("s_min") == sig.minute &&
                    r.optBoolean("enable", false) && r.optJSONObject("desired_states")?.optBoolean("on") == sig.on
            }
            val readOk = ok(onId, onSig) && ok(offId, offSig)
            _testResult.value = _testResult.value + (dev.id to "Waiting for the switch to run the test \u2026")
            scope.launch {
                delay(java.time.Duration.between(LocalDateTime.now(), offAt.withSecond(0)).toMillis().coerceAtLeast(0) + 90_000L)
                val msg = try {
                    mutex.withLock {
                        val left = readRules(c).rules.filter { it.optString("id") == onId || it.optString("id") == offId }
                        val stillOn = try { c.call("get_device_info").optBoolean("device_on") } catch (_: Exception) { null }
                        val cleared = left.none { it.optBoolean("enable", false) }
                        if (left.isNotEmpty()) removeIds(c, left.map { it.optString("id") })
                        LightStore.setTestIds(dev.id, LightStore.testIds(dev.id) - setOf(onId, offId))
                        buildString {
                            append(
                                if (cleared) "\u2713 The switch ran its one-time rules and cleared them by itself. "
                                else "\u26A0 The test rules were still active on the switch after their time. "
                            )
                            append(
                                when (stillOn) {
                                    false -> "The light is off now, as the test planned. "
                                    true -> "\u26A0 The light is still on, although the test turned it off. "
                                    null -> ""
                                }
                            )
                            append("Did you see it turn on and then off on its own?")
                        }
                    }
                } catch (e: Exception) {
                    "Couldn't check the result (${e.message}). The test rules are removed on the next check."
                }
                LightStore.appendLog("Test ${dev.name}: $msg")
                _testResult.value = _testResult.value + (dev.id to msg)
            }
            val f = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
            "Saved on the switch: on at ${onAt.format(f)} (${onSig.brightness}%), off at ${offAt.format(f)}. " +
                (if (readOk) "Read back \u2713. " else "\u26A0 They didn't read back as written, so this may not work. ") +
                "Now close CamDeck or unplug the router and watch the light. The result shows here about 90 seconds after the off time."
        }
    }

    suspend fun removeTestRules(dev: LightDevice): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val ids = LightStore.testIds(dev.id)
            if (ids.isEmpty()) return@withContext "No test rules on this switch."
            val c = clientFor(dev)
            val present = readRules(c).rules.map { it.optString("id") }.toSet()
            removeIds(c, ids.filter { it in present })
            val left = readRules(c).rules.map { it.optString("id") }.toSet()
            val remaining = ids.filter { it in left }.toSet()
            LightStore.setTestIds(dev.id, remaining)
            if (remaining.isEmpty()) "Test rules removed." else "Couldn't remove ${remaining.size} test rule(s); try again."
        }
    }

    /**
     * Removes every rule CamDeck wrote on [dev] (the Kasa app's own schedules stay) and checks they
     * are gone. Throws if the switch can't be reached or a rule is still there.
     */
    suspend fun clearDevice(dev: LightDevice): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = clientFor(dev)
            val owned = LightStore.owned(dev.id) + LightStore.testIds(dev.id)
            val present = readRules(c).rules.map { it.optString("id") }.toSet()
            val gone = owned.filter { it in present }
            removeIds(c, gone)
            val left = readRules(c).rules.map { it.optString("id") }.toSet()
            val still = owned.filter { it in left }
            if (still.isNotEmpty()) throw TpLinkException("${still.size} CamDeck rule(s) are still on ${dev.name}.")
            LightStore.setOwned(dev.id, emptySet())
            LightStore.setTestIds(dev.id, emptySet())
            LightStore.appendLog("Removed ${gone.size} CamDeck rule(s) from ${dev.name}")
            "Removed ${gone.size} CamDeck rule(s) from ${dev.name}."
        }
    }

    // ------------------------------------------------------------------ text

    fun dayBit(d: DayOfWeek): Int = 1 shl (d.value % 7)

    fun describe(e: PlannedEvent): String {
        val f = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US)
        val what = if (!e.on) "off" else "on ${e.brightness}%"
        return "${e.at.format(f)}: $what" + if (e.stepName.isNotBlank()) " (${e.stepName})" else ""
    }
}
