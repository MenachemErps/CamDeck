package app.camdeck.lights

import app.camdeck.data.Prefs
import app.camdeck.util.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private class RuleAbort(message: String, val lock: Boolean) : Exception(message)

/**
 * Runs the light rules ([SmartRule]) on the legacy (port 9999) switches. Called by [LightSync] when [LightStore.rulesMode] is on.
 *
 * Which switches: only those marked [LightDevice.legacy]. Switches added on the rules screen are marked when added. A switch saved
 * before the mark existed (or added on the Kasa-account screen) is checked quickly on port 9999 at each sync and marked once it
 * answers; a Kasa / Tapo switch that doesn't answer there is left to the older plan and never sets off a network search. One switch
 * on the list twice (same MAC or same address, for example once from each screen) is used once and reported ([distinctSwitches]):
 * two entries would otherwise fight, one writing the rules and the other deleting them.
 *
 * Writing: the orders of the next 7 days become one-time rules on each switch, plus the weekly backup rules; stale and spent CamDeck
 * rules are deleted; rules made in another app are never touched. After writing, the switch is read back and the difference applied
 * again, at most [ROUNDS] times, so a lost answer never leads to a blind repeat. Before every write the switch must still be on
 * CamDeck's list, so removing a switch while a sync runs never leaves new CamDeck rules behind on it. With no rules at all the
 * switches are still synced, against an empty plan, so deleting the last rule also takes its orders off the switches. Writing and
 * [LegacyTools.clearDevice] take turns ([exclusive]), so "Remove CamDeck's rules" never races a sync.
 *
 * Stopping (review pass 9): the Shabbos / Yom Tov lock and the time limit are checked only between rounds, never between the writes
 * of one round. A round can delete a rule and then add the one that takes its time slot; stopping between the two used to leave the
 * switch without either, and when the lock was the reason no sync could put it back until Shabbos was over. A switch, and each
 * round, is only started when the lock is more than [LOCK_LOOKAHEAD_MIN] minutes away; the lock itself starts an hour before candle
 * lighting, so a round that is finished inside it is still well before Shabbos.
 *
 * An order due within [SOON_SEC] seconds of the sync is not written as a rule (by the time it is on the switch its minute may have
 * started, and whether the switch still runs it then isn't measured): CamDeck switches the light itself at that time ([splitSoon]).
 * If the switch already holds that rule from an earlier sync it is left there ([LegacyPlan.diff]'s keep), so a failed direct order
 * still has the switch's own; doing it twice does no harm. Not in the Shabbos / Yom Tov window, where it is written as a rule like any
 * other; and a direct order (or its retry) that would run inside that window is dropped. An order already due but not yet done when
 * the next sync starts is kept ([carryOver]): that sync's plan starts from "now", so it no longer lists it.
 *
 * Weekly copies (backups): when a more specific rule replaces a rule on some day in the next 7 days (one Shabbos, every Yom Tov, a
 * skip), that rule's weekly copy is taken off that switch ([RuleCompile.overridden]); the one-time rules cover the week, and the copy
 * goes back on at the first sync after the day has passed. Before, the switch still fired the copy that day by itself.
 *
 * A rule the switch refuses (a time it already holds, [ERR_CONFLICT]; a full rule list; a bad value) is reported by its time and the
 * switch's other rules are still written. Only a lost connection ends the switch's turn.
 *
 * Brightness: a switch rule can only turn on or off. So after every OFF (and right now) CamDeck sets the level the next ON should
 * have while the light is off (100% when that ON has no level), and an ON with a level also sets it if the light was already on.
 * If the light is on when a preset is due (someone turned it on by hand), CamDeck tries again every [LIT_POLL_MS] until it is off,
 * up to [PRESET_GAP_MIN] minutes before the next ON. A preset is never made within [PRESET_GAP_MIN] minutes of a scheduled ON on that
 * switch: if the switch's own ON fired in the middle of a preset, the preset's safety check would see the light come on and switch it
 * off again. The presets run in this app: when the tablet is off the switch's rules still fire, at the level last set.
 *
 * No preset is made inside the Shabbos / Yom Tov window ([LightPlanner.locked]: CamDeck writes nothing to the switches then, and a
 * preset is a write): not at its planned time ([outsideLock]), not as a retry, and it is checked again right before each attempt. An
 * ON that falls inside the window therefore comes up at the level last set before it.
 *
 * Only network failures (no answer, refused, timed out) mark a switch as unreachable and start a search for its new address. Any
 * other failure is reported as an error and logged, so a bug never turns into a network scan on every sync.
 */
object RuleSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val presetLock = Any()
    private val writeLock = Any()
    private var presetJob: Job? = null
    private var directJob: Job? = null
    /** Direct orders handed to [directJob] and not yet done or given up. Guarded by [presetLock]. */
    private var directPending: List<RuleEvent> = emptyList()
    private const val ROUNDS = 3
    private const val DEVICE_BUDGET_MS = 120_000L
    private const val PRESET_GAP_MIN = 2L
    private const val LIT_POLL_MS = 120_000L
    private const val LIT_GIVE_UP_HOURS = 12L
    /** A switch, and each round of writes to it, only starts when the Shabbos / Yom Tov lock is at least this far away. */
    internal const val LOCK_LOOKAHEAD_MIN = 10L
    internal const val SOON_SEC = 90L
    /** A due direct order older than this is no longer carried into the next sync's list (it's too late to be useful). */
    internal const val CARRY_MAX_MIN = 10L
    /** The switch's answer to a rule that fires at the same time as one it already holds ("rule is conflict"). */
    private const val ERR_CONFLICT = -12
    private val WHEN = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US)
    private val BACKOFF = longArrayOf(5_000L, 20_000L, 60_000L)

    /** Runs [block] while no sync is writing to the switches (and keeps the next sync waiting until it is done). Blocking. */
    fun <T> exclusive(block: () -> T): T = synchronized(writeLock) { block() }

    fun run(cfg: LightConfig, planner: LightPlanner): SyncReport = exclusive { runLocked(cfg, planner) }

    /** True when the lock is on now or starts within [LOCK_LOOKAHEAD_MIN] minutes of [now] (pure, unit-tested). */
    internal fun lockedSoon(now: LocalDateTime, locked: (LocalDateTime) -> Boolean): Boolean =
        locked(now) || locked(now.plusMinutes(LOCK_LOOKAHEAD_MIN))

    /**
     * [events] split into the orders CamDeck carries out itself (due by [now] + [SOON_SEC], outside the Shabbos / Yom Tov window) and
     * those written to the switches (pure, unit-tested).
     */
    internal fun splitSoon(
        events: List<RuleEvent>,
        now: LocalDateTime,
        locked: (LocalDateTime) -> Boolean,
    ): Pair<List<RuleEvent>, List<RuleEvent>> {
        val limit = now.plusSeconds(SOON_SEC)
        return events.partition { !it.at.isAfter(limit) && !locked(it.at) }
    }

    /**
     * The direct orders for the new list: [fresh] plus those of the old list ([pending]) that are already due by [now], not older than
     * [CARRY_MAX_MIN], and whose rule still exists ([live]). The new sync's plan starts at [now], so without this an order due a few
     * seconds earlier (still waiting for its retry, or not reached yet) would be dropped and never done. Each order once, by time
     * (pure, unit-tested).
     */
    internal fun carryOver(
        pending: List<RuleEvent>,
        fresh: List<RuleEvent>,
        now: LocalDateTime,
        live: (RuleEvent) -> Boolean,
    ): List<RuleEvent> {
        val oldest = now.minusMinutes(CARRY_MAX_MIN)
        val kept = pending.filter { !it.at.isAfter(now) && !it.at.isBefore(oldest) && live(it) }
        return (kept + fresh).distinctBy { Triple(it.deviceId, it.at, it.on) }.sortedBy { it.at }
    }

    /** The weekly copies to write: those of [ids]' switches whose rule wasn't replaced this week ([overridden]) (pure, unit-tested). */
    internal fun liveBackups(backups: List<BackupRule>, ids: Set<String>, overridden: Set<String>): List<BackupRule> =
        backups.filter { it.deviceId in ids && RuleCompiler.overrideKey(it.ruleId, it.deviceId) !in overridden }

    /** The current address of switch [id] in [found] (MAC -> IP), matching the MAC in any notation, or null (pure, unit-tested). */
    internal fun foundIp(found: Map<String, String>, id: String): String? {
        found[id]?.let { return it }
        val k = macKey(id)
        if (k.isEmpty()) return null
        return found.entries.firstOrNull { macKey(it.key) == k }?.value
    }

    private fun runLocked(cfg: LightConfig, planner: LightPlanner): SyncReport {
        val now = System.currentTimeMillis()
        markLegacy(cfg.devices)
        val (devices, dupNotes) = distinctSwitches(LightStore.config.value.devices.filter { it.legacy })
        if (devices.isEmpty()) {
            cancelPresets()
            return SyncReport(now, false, "No port-9999 switches yet. Add them under Switches (Find switches, or Add by IP).")
        }
        val all = LightStore.rules.value
        val rules = all.filter { it.enabled && it.actions.isNotEmpty() }
        if (rules.isNotEmpty() && !planner.hasLocation && rules.any { it.time.base != TimeBase.CLOCK }) {
            return SyncReport(now, false, "Set your town in Settings \u2192 Weather, so CamDeck can work out the zmanim.")
        }
        if (rules.isEmpty()) cancelPresets()
        val ldt = LocalDateTime.now()
        val ids = devices.map { it.id }.toSet()
        val comp = RuleCompiler.compile(rules, PlannerCalendar(planner), ldt, ldt.plusDays(7))
        val events = comp.events.filter { it.deviceId in ids }
        val (soon, later) = splitSoon(events, ldt) { planner.locked(it) }
        val bk = RuleCompiler.backups(rules, Prefs.current.candleMinutes)
        val bkAll = bk.rules.filter { it.deviceId in ids }
        val bkLive = liveBackups(bkAll, ids, comp.overridden)
        val want = LegacyPlan.want(later, bkLive, ldt.toLocalDate())
        // Orders CamDeck does itself in the next 90 seconds: their rules may stay on a switch that already holds them.
        val keepSoon = soon.groupBy { it.deviceId }.mapValues { (_, l) -> l.map { LegacyRules.once(LegacyPlan.onceName(it), it.on, it.at) } }
        val ruleNames = all.associate { it.id to it.name }
        val devNames = devices.associate { it.id to it.name }

        val reports = LinkedHashMap<String, DeviceReport>()
        var stopped = false
        var found: Map<String, String>? = null
        for (dev0 in devices) {
            if (stopped || lockedSoon(LocalDateTime.now()) { planner.locked(it) }) {
                stopped = true
                reports[dev0.id] = DeviceReport(dev0.id, false, "Not written: Shabbos / Yom Tov is about to start.")
                continue
            }
            var dev = dev0
            val planned = events.filter { it.deviceId == dev.id }.map { describe(it, ruleNames) }
            val w = want.rules[dev.id].orEmpty()
            val keep = keepSoon[dev.id].orEmpty()
            var r = syncDevice(dev, w, keep, planned, planner)
            if (r.unreachable) {
                val f = found ?: (try { findLegacy() } catch (_: Exception) { emptyMap() }).also { found = it }
                val ip = foundIp(f, dev.id)
                if (ip != null && ip != dev.ip) {
                    LightStore.update { c -> c.copy(devices = c.devices.map { if (it.id == dev.id) it.copy(ip = ip) else it }) }
                    LightStore.appendLog("${dev.name} moved to $ip")
                    dev = dev.copy(ip = ip)
                    r = syncDevice(dev, w, keep, planned, planner)
                }
            }
            if (r.stoppedForLock) stopped = true
            reports[dev.id] = r
        }
        if (rules.isNotEmpty()) schedulePresets(events) { planner.locked(it) }
        val liveRules = rules.map { it.id }.toSet()
        runDirect(soon, ldt, { it.ruleId in liveRules && it.deviceId in ids }) { planner.locked(it) }

        val notes = ArrayList<String>()
        notes += dupNotes
        soon.forEach { e ->
            notes += "${devNames[e.deviceId] ?: e.deviceId}: ${describe(e, ruleNames)} is less than ${SOON_SEC / 60 + 1} minutes away, " +
                "so CamDeck switches it itself instead of writing it to the switch."
        }
        comp.clashes.forEach { c ->
            val names = c.ruleIds.map { ruleNames[it]?.ifBlank { null } ?: "unnamed" }.joinToString("\", \"", "\"", "\"")
            notes += "${devNames[c.deviceId] ?: c.deviceId}: rules $names give different orders at ${c.at.format(WHEN)}. The more specific one is used."
        }
        (bkAll - bkLive.toSet()).distinctBy { it.ruleId to it.deviceId }.forEach { b ->
            val name = ruleNames[b.ruleId]?.ifBlank { null } ?: "unnamed"
            notes += "${devNames[b.deviceId] ?: b.deviceId}: the weekly copy of \"$name\" is off the switch this week, because another rule " +
                "replaces it on one day. It goes back on after that day."
        }
        notes += comp.unresolved
        notes += bk.cannot
        val bad = reports.values.count { !it.ok }
        val at = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US).format(LocalDateTime.now())
        val summary = when {
            bad != 0 -> "$bad of ${reports.size} switches need attention ($at)."
            rules.isEmpty() -> "No light rules yet ($at): no CamDeck rules are left on the ${reports.size} switches. Add one under Rules."
            else -> "Checked \u2713 $at: the rules for the next 7 days were read back from all ${reports.size} switches and match."
        }
        EventLog.log("Lights", summary)
        return SyncReport(System.currentTimeMillis(), bad == 0 && rules.isNotEmpty(), summary, reports, real = true, notes = notes)
    }

    /** The 12 hex digits of a MAC address in any notation ("AA:BB:..", "aa-bb-..", "aabb.."), or "" when [id] isn't one. */
    internal fun macKey(id: String): String {
        val hex = id.filter { it.isLetterOrDigit() }.uppercase(Locale.US)
        return if (hex.length == 12 && hex.all { it in '0'..'9' || it in 'A'..'F' }) hex else ""
    }

    private fun sameSwitch(a: LightDevice, b: LightDevice): Boolean {
        val ma = macKey(a.id)
        if (ma.isNotEmpty() && ma == macKey(b.id)) return true
        return a.ip.isNotBlank() && a.ip.trim() == b.ip.trim()
    }

    /** [list] with each physical switch once (the first entry wins), and a note for every extra entry (pure, unit-tested). */
    internal fun distinctSwitches(list: List<LightDevice>): Pair<List<LightDevice>, List<String>> {
        val kept = ArrayList<LightDevice>()
        val notes = ArrayList<String>()
        for (d in list) {
            val same = kept.firstOrNull { sameSwitch(it, d) }
            if (same == null) {
                kept += d
            } else {
                notes += "\"${d.name}\" and \"${same.name}\" are the same switch (${d.ip}). CamDeck uses \"${same.name}\"; remove " +
                    "\"${d.name}\" under Switches and choose \"${same.name}\" in its rules instead."
            }
        }
        return kept to notes
    }

    /** Marks every unmarked switch that answers on port 9999 (a quick port check first, so Kasa / Tapo switches cost under a second). */
    private fun markLegacy(devs: List<LightDevice>) {
        for (d in devs) {
            if (d.legacy || d.ip.isBlank()) continue
            val answers = open9999(d.ip, 800) && try {
                LegacyKasaClient(d.ip, timeoutMs = 3_000).sysinfo()
                true
            } catch (_: Exception) {
                false
            }
            if (answers) {
                LightStore.update { c -> c.copy(devices = c.devices.map { if (it.id == d.id) it.copy(legacy = true) else it }) }
                LightStore.appendLog("${d.name} answers on port 9999, so the light rules use it now.")
            }
        }
    }

    private fun describe(e: RuleEvent, ruleNames: Map<String, String>): String {
        val what = if (!e.on) "off" else if (e.brightness != null) "on ${e.brightness}%" else "on"
        val name = ruleNames[e.ruleId].orEmpty()
        return "${e.at.format(WHEN)}: $what" + if (name.isNotBlank()) " ($name)" else ""
    }

    private fun refusalText(rule: JSONObject, e: TpLinkException): String {
        val act = if (rule.optInt("sact") == 1) "on" else "off"
        return if (e.code == ERR_CONFLICT) {
            "The switch refused $act at ${LegacyPlan.whenText(rule)}: it already holds a rule at that time. Tap Test \u2192 Show the rules on this switch to see it."
        } else {
            "The switch refused $act at ${LegacyPlan.whenText(rule)} (${e.message ?: "error ${e.code}"})."
        }
    }

    /** What's wrong with a switch clock [driftMin] minutes away from the tablet's, or null when it's close enough (pure, unit-tested). */
    internal fun clockProblem(driftMin: Long): String? = when {
        driftMin <= 3 -> null
        driftMin in 55..65 ->
            "This switch's clock is an hour off, usually its time zone or daylight-saving setting, so its rules would fire an hour " +
                "early or late. Set Location and Time for it in the Kasa app."
        else -> "This switch's clock is $driftMin min off, so its rules would fire at the wrong time. It sets its clock from the " +
            "internet; check that it's online."
    }

    private fun syncDevice(
        dev: LightDevice, want: List<JSONObject>, keep: List<JSONObject>, planned: List<String>, planner: LightPlanner,
    ): DeviceReport {
        val t0 = System.currentTimeMillis()
        // Before each write: only that the switch is still on CamDeck's list. Never the lock or the time limit, so a round is never
        // cut between a delete and the add that takes its slot.
        fun stillListed() {
            if (LightStore.config.value.devices.none { it.id == dev.id }) throw RuleAbort("Removed from the list while it was being written.", false)
        }
        // Before each round (a whole set of writes): the lock, with [LOCK_LOOKAHEAD_MIN] to spare, and the time limit.
        fun roundGuard() {
            if (lockedSoon(LocalDateTime.now()) { planner.locked(it) }) {
                throw RuleAbort("Stopped: Shabbos / Yom Tov is about to start. Nothing more was written.", true)
            }
            if (System.currentTimeMillis() - t0 > DEVICE_BUDGET_MS) throw RuleAbort("Took too long; it will be tried again.", false)
            stillListed()
        }
        val c = LegacyKasaClient(dev.ip)
        return try {
            val problems = ArrayList<String>()
            val notes = ArrayList<String>()
            try {
                clockProblem(abs(Duration.between(c.clock(), LocalDateTime.now()).toMinutes()))?.let { problems += it }
            } catch (e: TpLinkException) {
                if (e.code == TpLinkClient.ERR_HTTP) throw e
                notes += "Couldn't read this switch's clock."
            }
            var have = c.rules()
            var d = LegacyPlan.diff(want, have.list, keep)
            // Rules the switch refused, by name, with why. They are reported; the switch's other rules are still written.
            val refused = LinkedHashMap<String, String>()
            var added = 0
            var round = 0
            while ((d.add.any { it.optString("name") !in refused } || d.deleteIds.isNotEmpty()) && round < ROUNDS) {
                roundGuard()
                round++
                val first = d.deleteFirst.toSet()
                for (id in d.deleteFirst) {
                    stillListed()
                    deleteQuiet(c, id)
                }
                for (r in d.add) {
                    val name = r.optString("name")
                    if (name in refused) continue
                    stillListed()
                    try {
                        c.addRule(r)
                        added++
                    } catch (e: TpLinkException) {
                        when (e.code) {
                            TpLinkClient.ERR_AMBIGUOUS -> added++
                            TpLinkClient.ERR_HTTP -> throw e
                            else -> refused[name] = refusalText(r, e)
                        }
                    }
                }
                for (id in d.deleteIds) {
                    if (id in first) continue
                    stillListed()
                    deleteQuiet(c, id)
                }
                have = c.rules()
                d = LegacyPlan.diff(want, have.list, keep)
            }
            if (want.isNotEmpty() && !have.enabled) {
                roundGuard()
                try {
                    c.request("schedule", "set_overall_enable", JSONObject().put("enable", 1), change = true)
                } catch (e: TpLinkException) {
                    if (e.code == TpLinkClient.ERR_HTTP) throw e
                }
                have = c.rules()
                if (!have.enabled) problems += "Schedules are switched off on this switch, so its rules won't run. Turn Schedule on for it in the Kasa app."
            }
            for (b in d.blocked) {
                val who = b.other.optString("name").ifBlank { "a schedule" }
                val act = if (b.rule.optInt("sact") == 1) "on" else "off"
                problems += "Not written: $act at ${LegacyPlan.whenText(b.rule)}, because \"$who\" from the Kasa / Tapo app already fires " +
                    "at that time and the switch keeps only one rule per time. Delete or move that schedule in the app."
            }
            d.add.forEach { r -> refused[r.optString("name")]?.let { problems += it } }
            val notBack = d.add.count { it.optString("name") !in refused }
            if (notBack > 0) problems += "$notBack rule(s) didn't read back from the switch the way they were written."
            if (d.deleteIds.isNotEmpty()) problems += "${d.deleteIds.size} old CamDeck rule(s) are still on the switch."
            if (added > 0) {
                notes += "New rules were written to ${dev.name}. If it also has a Smart Action in the Tapo / Kasa app for the same " +
                    "times, turn that one off so it doesn't fire as well."
            }
            val ok = problems.isEmpty()
            val msg = when {
                !ok -> problems.joinToString(" ")
                want.isEmpty() && planned.isEmpty() -> "Nothing planned for it in the next 7 days; checked."
                want.isEmpty() -> "Checked; its next order is done by CamDeck directly (see below)."
                else -> "\u2713 ${want.size} rule(s) on the switch, read back and matching."
            }
            DeviceReport(dev.id, ok, msg, planned, notes, have.list.size, 0)
        } catch (a: RuleAbort) {
            DeviceReport(dev.id, false, a.message ?: "Stopped.", planned, stoppedForLock = a.lock)
        } catch (e: TpLinkException) {
            val gone = e.code == TpLinkClient.ERR_HTTP
            DeviceReport(dev.id, false, if (gone) "Couldn't reach it at ${dev.ip}." else (e.message ?: "Error"), planned, unreachable = gone)
        } catch (e: IOException) {
            DeviceReport(dev.id, false, "Couldn't reach it at ${dev.ip}: ${e.message ?: e.javaClass.simpleName}", planned, unreachable = true)
        } catch (e: Exception) {
            EventLog.log("Lights", "${dev.name}: unexpected ${e.javaClass.simpleName}: ${e.message}")
            DeviceReport(
                dev.id, false,
                "Something went wrong while talking to it (${e.message ?: e.javaClass.simpleName}); it will be tried again.", planned
            )
        }
    }

    /** Deletes one rule; a lost answer is left to the read-back that follows. */
    private fun deleteQuiet(c: LegacyKasaClient, id: String) {
        try { c.deleteRule(id) } catch (e: TpLinkException) { if (e.code != TpLinkClient.ERR_AMBIGUOUS) throw e }
    }

    // ------------------------------------------------------------------ orders done directly

    private fun directDone(e: RuleEvent) {
        synchronized(presetLock) { directPending = directPending - e }
    }

    /**
     * Carries out [fresh] (from [splitSoon]) and the old list's orders that are due but not done yet ([carryOver]) at their time: the
     * level first, then on, so the light comes straight up at it. Replaces the previous list; an order done twice does no harm (on is
     * on). Before every attempt, an order (or its retry) that now falls in the Shabbos / Yom Tov window ([locked]) is dropped.
     */
    private fun runDirect(
        fresh: List<RuleEvent>,
        now: LocalDateTime,
        live: (RuleEvent) -> Boolean,
        locked: (LocalDateTime) -> Boolean,
    ) {
        synchronized(presetLock) {
            directJob?.cancel()
            directJob = null
            val orders = carryOver(directPending, fresh, now, live)
            directPending = orders
            if (orders.isEmpty()) return
            directJob = scope.launch {
                order@ for (e in orders) {
                    val wait = Duration.between(LocalDateTime.now(), e.at).toMillis()
                    if (wait > 0) delay(wait)
                    val dev = presetDevice(e.deviceId)
                    if (dev == null) {
                        directDone(e)
                        continue
                    }
                    val what = if (e.on) "on" else "off"
                    for (attempt in 0..BACKOFF.size) {
                        if (locked(LocalDateTime.now())) {
                            LightStore.appendLog("${dev.name}: not turned $what by CamDeck, because Shabbos / Yom Tov has started")
                            directDone(e)
                            continue@order
                        }
                        try {
                            val c = LegacyKasaClient(dev.ip)
                            if (e.on) {
                                e.brightness?.let { c.setBrightness(it) }
                                c.setOn(true)
                            } else {
                                c.setOn(false)
                            }
                            LightStore.appendLog("${dev.name}: turned $what by CamDeck (due too soon for a switch rule)")
                            break
                        } catch (x: kotlinx.coroutines.CancellationException) {
                            throw x
                        } catch (x: Exception) {
                            if (attempt == BACKOFF.size) {
                                LightStore.appendLog("${dev.name}: couldn't turn it $what (${x.message ?: x.javaClass.simpleName})")
                            } else {
                                delay(BACKOFF[attempt])
                            }
                        }
                    }
                    directDone(e)
                }
            }
        }
    }

    // ------------------------------------------------------------------ brightness

    /** One brightness change: at [at], set [deviceId] to [level]. [whileOn]: only if the light is on; otherwise only if it is off. */
    internal data class Act(val at: LocalDateTime, val deviceId: String, val level: Int, val whileOn: Boolean)

    /** When to set which level, for [events] (pure, unit-tested). */
    internal fun presetPlan(events: List<RuleEvent>, now: LocalDateTime): List<Act> {
        val out = ArrayList<Act>()
        for ((id, evs) in events.groupBy { it.deviceId }) {
            val s = evs.sortedBy { it.at }
            val ons = s.filter { it.on }
            fun nextLevel(after: LocalDateTime): Int = s.firstOrNull { it.on && it.at.isAfter(after) }?.brightness ?: 100
            fun nearOn(t: LocalDateTime): Boolean = ons.any { abs(Duration.between(it.at, t).toMinutes()) < PRESET_GAP_MIN }
            if (!nearOn(now)) out += Act(now, id, nextLevel(now), false)
            for (e in s) {
                if (!e.on) {
                    val t = e.at.plusMinutes(1)
                    if (!nearOn(t)) out += Act(t, id, nextLevel(e.at), false)
                } else if (e.brightness != null) {
                    out += Act(e.at.plusSeconds(20), id, e.brightness, true)
                }
            }
        }
        return out.sortedWith(compareBy({ it.at }, { it.deviceId }))
    }

    /**
     * The changes of [acts] that don't fall inside the Shabbos / Yom Tov window ([locked]). A brightness change is a write to the
     * switch, and CamDeck writes nothing to the switches then (pure, unit-tested).
     */
    internal fun outsideLock(acts: List<Act>, locked: (LocalDateTime) -> Boolean): List<Act> = acts.filter { !locked(it.at) }

    /** Until when a preset that found the light on keeps trying: [PRESET_GAP_MIN] before the switch's next ON (pure, unit-tested). */
    internal fun litRetryUntil(a: Act, events: List<RuleEvent>): LocalDateTime {
        val nextOn = events.filter { it.deviceId == a.deviceId && it.on && it.at.isAfter(a.at) }.minOfOrNull { it.at }
        return nextOn?.minusMinutes(PRESET_GAP_MIN) ?: a.at.plusHours(LIT_GIVE_UP_HOURS)
    }

    fun cancelPresets() {
        synchronized(presetLock) {
            presetJob?.cancel()
            presetJob = null
            directJob?.cancel()
            directJob = null
            directPending = emptyList()
        }
    }

    /**
     * After a restart the brightness changes that are still ahead need to run. Those that fall inside the Shabbos / Yom Tov window are
     * left out ([schedulePresets]): nothing is written to the switches then.
     */
    fun ensurePresets(cfg: LightConfig, planner: LightPlanner) {
        if (synchronized(presetLock) { presetJob?.isActive == true }) return
        val rules = LightStore.rules.value.filter { it.enabled && it.actions.isNotEmpty() }
        if (rules.isEmpty()) return
        val ldt = LocalDateTime.now()
        val ids = distinctSwitches(cfg.devices.filter { it.legacy }).first.map { it.id }.toSet()
        val comp = RuleCompiler.compile(rules, PlannerCalendar(planner), ldt, ldt.plusDays(7))
        schedulePresets(comp.events.filter { it.deviceId in ids }) { planner.locked(it) }
    }

    /** The switch for a preset, or null when presets should stop (lighting off, rules mode off) or the switch is gone. */
    private fun presetDevice(id: String): LightDevice? {
        val cfg = LightStore.config.value
        if (!cfg.enabled || !LightStore.rulesMode.value) return null
        return cfg.devices.firstOrNull { it.id == id && it.legacy }
    }

    /**
     * Runs the brightness changes for [events]. A change is a write to the switch, so none is made inside the Shabbos / Yom Tov window
     * ([locked]): those are left out of the plan ([outsideLock]), and the window is checked again right before each attempt, in case
     * the times were worked out again since the plan was made.
     */
    private fun schedulePresets(events: List<RuleEvent>, locked: (LocalDateTime) -> Boolean) {
        val acts = outsideLock(presetPlan(events, LocalDateTime.now()), locked)
        synchronized(presetLock) {
            presetJob?.cancel()
            presetJob = scope.launch {
                for (a in acts) {
                    val wait = Duration.between(LocalDateTime.now(), a.at).toMillis()
                    if (wait > 0) delay(wait)
                    val cfg = LightStore.config.value
                    if (!cfg.enabled || !LightStore.rulesMode.value) return@launch
                    val dev = presetDevice(a.deviceId) ?: continue
                    var lit = false
                    for (attempt in 0..BACKOFF.size) {
                        if (locked(LocalDateTime.now())) {
                            LightStore.appendLog("${dev.name}: brightness not set to ${a.level}%, because Shabbos / Yom Tov has started")
                            break
                        }
                        try {
                            lit = !applyAct(dev.ip, a)
                            break
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (attempt == BACKOFF.size) {
                                LightStore.appendLog("${dev.name}: couldn't set the brightness to ${a.level}% (${e.message ?: e.javaClass.simpleName})")
                            } else {
                                delay(BACKOFF[attempt])
                            }
                        }
                    }
                    // The light was on (turned on by hand): set the level once it is off, before the next ON. A child of this job,
                    // so the next sync's plan cancels it.
                    if (lit) {
                        val until = litRetryUntil(a, events)
                        launch { presetWhenOff(a, until, locked) }
                    }
                }
            }
        }
    }

    private suspend fun presetWhenOff(a: Act, until: LocalDateTime, locked: (LocalDateTime) -> Boolean) {
        while (LocalDateTime.now().plusNanos(LIT_POLL_MS * 1_000_000).isBefore(until)) {
            delay(LIT_POLL_MS)
            val dev = presetDevice(a.deviceId) ?: return
            if (locked(LocalDateTime.now())) {
                LightStore.appendLog("${dev.name}: brightness not set to ${a.level}%, because Shabbos / Yom Tov has started")
                return
            }
            try {
                if (applyAct(dev.ip, a)) return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not reachable right now: try again at the next poll.
            }
        }
        presetDevice(a.deviceId)?.let { LightStore.appendLog("${it.name}: stayed on, so its brightness couldn't be set to ${a.level}% before the next ON") }
    }

    /**
     * Applies one brightness change. Returns false when a preset found the light on and so left it alone; throws when the level
     * wasn't confirmed, so the caller retries.
     */
    private fun applyAct(ip: String, a: Act): Boolean {
        val c = LegacyKasaClient(ip)
        if (a.whileOn) {
            val info = c.sysinfo()
            if (info.optInt("relay_state", 0) != 0 && info.optInt("brightness", -1) != a.level) c.setBrightness(a.level)
            return true
        }
        return when (c.presetBrightnessWhileOff(a.level)) {
            LegacyKasaClient.Preset.DONE -> true
            LegacyKasaClient.Preset.LIGHT_IS_ON -> false
            LegacyKasaClient.Preset.NOT_CONFIRMED -> throw TpLinkException("the switch didn't confirm the new level")
        }
    }

    // ------------------------------------------------------------------ finding switches (port 9999, no password)

    private fun deviceOf(ip: String, info: JSONObject): LightDevice = LightDevice(
        id = info.optString("mac").ifBlank { info.optString("mic_mac") }.ifBlank { ip },
        ip = ip,
        name = info.optString("alias").ifBlank { ip },
        model = info.optString("model"),
        legacy = true,
    )

    /** Adds one legacy switch by its IP address. */
    suspend fun probe(ip: String): LightDevice = withContext(Dispatchers.IO) {
        deviceOf(ip, LegacyKasaClient(ip, timeoutMs = 3_000).sysinfo())
    }

    private fun open9999(ip: String, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, LegacyKasaClient.PORT), timeoutMs) }
        true
    } catch (_: Exception) {
        false
    }

    /** Every legacy Kasa switch on the chosen network (see [LightStore.scanSubnet]; the tablet's own when none is chosen). */
    suspend fun scan(progress: (String) -> Unit): List<LightDevice> = withContext(Dispatchers.IO) {
        val own = LightSync.ownSubnet()
        val prefix = LightStore.scanSubnet().ifBlank { own }
            ?: throw TpLinkException("The tablet doesn't seem to be on Wi-Fi. To search anyway, type the network the switches are on (for example 192.168.1.x).")
        val timeout = if (prefix == own) 400 else 800
        progress("Looking for switches around $prefix.x \u2026")
        val gate = Semaphore(32)
        val open = (1..254).map { i ->
            async { gate.withPermit { val ip = "$prefix.$i"; if (open9999(ip, timeout)) ip else null } }
        }.awaitAll().filterNotNull()
        progress("Asking ${open.size} switch(es) what they are \u2026")
        open.mapNotNull { ip ->
            try { deviceOf(ip, LegacyKasaClient(ip, timeoutMs = 3_000).sysinfo()) } catch (_: Exception) { null }
        }
    }

    /** MAC -> current IP of the legacy switches found now (used when a switch moved). Blocking; called from the sync thread. */
    fun findLegacy(): Map<String, String> = runBlocking { scan { }.associate { it.id to it.ip } }
}
