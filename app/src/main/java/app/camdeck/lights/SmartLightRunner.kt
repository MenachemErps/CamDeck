package app.camdeck.lights

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Carries out the Smart rules from the tablet (TESTING PHASE): every 20 seconds it works out which orders are due and sends them to
 * the switches over the legacy local protocol. Nothing is sent unless "running" is on. Separate from [LightSync]: the two don't
 * share switches, rules or settings.
 *
 *  - An ON with a level: the level is set about 3 minutes before while the light is off (it stays off), then at the time the level
 *    again and on. A backup rule in the switch firing at the same minute then comes up at the right level too.
 *  - An OFF: off, then (when the setting is on) the level goes back to 100% while it stays off, so if the tablet is off at the next
 *    ON, the switch's own backup rule turns it on full.
 *  - Each order is tried 3 times; if the switch doesn't answer, CamDeck looks for it again (its address may have changed).
 *  - An order up to 10 minutes late (tablet restarting) is still carried out; per switch only the last one.
 */
object SmartLightRunner {
    private const val TICK_MS = 20_000L
    private const val REDISCOVER_MS = 10 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    @Volatile private var started = false
    // Used only with [mutex] held.
    private val presetDone = HashSet<String>()
    private var lastRediscover = 0L

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    private val clockF = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US)

    fun start(context: Context) {
        SmartLightStore.init(context)
        LightStore.init(context)
        if (started) return
        started = true
        scope.launch {
            while (isActive) {
                try {
                    tick()
                } catch (e: Exception) {
                    _status.value = "The last check failed: " + (e.message ?: e.javaClass.simpleName)
                }
                delay(TICK_MS)
            }
        }
    }

    fun calendar(): HolyCalendar = PlannerCalendar(LightSync.planner())

    /** Candle lighting's minutes before sunset (from Settings, through the planner), or null without a location. */
    fun candleMinutes(): Int? {
        val p = LightSync.planner()
        val fri = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))
        val s = p.sunset(fri) ?: return null
        val c = p.candles(fri) ?: return null
        return Duration.between(c, s).toMinutes().toInt()
    }

    fun locked(): Boolean = LightSync.planner().locked(LocalDateTime.now())

    // ------------------------------------------------------------------ running

    private suspend fun tick() {
        mutex.withLock { tickLocked() }
    }

    private fun tickLocked() {
        val cfg = SmartLightStore.config.value
        val now = LocalDateTime.now()
        if (!cfg.running) {
            _status.value = "Off: nothing is sent to the switches."
            return
        }
        if (cfg.switches.isEmpty()) {
            SmartLightStore.setLastDone(now)
            _status.value = "On, but there are no switches yet."
            return
        }
        val c = RuleCompiler.compile(cfg.rules, calendar(), now.minusMinutes(RuleTiming.GRACE_MIN + 1), now.plusMinutes(RuleTiming.LEAD_MIN + 1))
        val last = SmartLightStore.lastDone() ?: now.minusMinutes(1)
        val done = ArrayList<String>()
        for (e in RuleTiming.due(c.events, last, now)) done += fire(cfg, e)
        for (e in RuleTiming.presets(c.events, now)) {
            val key = e.deviceId + "@" + e.at
            if (!presetDone.add(key)) continue
            preset(cfg, e)?.let { done += it }
        }
        if (presetDone.size > 500) presetDone.clear()
        SmartLightStore.setLastDone(now)
        val head = "Running. Last check " + now.format(clockF).lowercase() + "."
        _status.value = if (done.isEmpty()) head else head + "\n" + done.joinToString("\n")
    }

    private fun fire(cfg: SmartLightConfig, e: RuleEvent): String {
        val sw = cfg.switches.firstOrNull { it.id == e.deviceId } ?: return "A rule names a switch that is no longer in the list."
        val what = if (e.on) "on" + (e.brightness?.let { " $it%" } ?: "") else "off"
        val err = attempt(sw) { c -> perform(c, e.on, e.brightness, cfg.fallbackFull) }
        val line = sw.name + " " + what + " (" + e.at.toLocalTime() + ")" + if (err == null) "" else " FAILED: $err"
        SmartLightStore.appendLog(line)
        return line
    }

    private fun preset(cfg: SmartLightConfig, e: RuleEvent): String? {
        val level = e.brightness ?: return null
        val sw = cfg.switches.firstOrNull { it.id == e.deviceId } ?: return null
        var result: LegacyKasaClient.Preset? = null
        val err = attempt(sw) { c -> result = c.presetBrightnessWhileOff(level) }
        return when {
            err != null -> "${sw.name}: couldn't set $level% ahead of time ($err)".also { SmartLightStore.appendLog(it) }
            result == LegacyKasaClient.Preset.NOT_CONFIRMED -> "${sw.name}: set $level% ahead of time, but it didn't read back".also { SmartLightStore.appendLog(it) }
            else -> null
        }
    }

    /** ON: the level first (while off it doesn't light the switch), then on. OFF: off, then back to 100% while off when [full]. */
    private fun perform(c: LegacyKasaClient, on: Boolean, level: Int?, full: Boolean) {
        if (on) {
            if (level != null) {
                try {
                    c.setBrightness(level)
                } catch (e: TpLinkException) {
                    // A switch that refuses a level (not a dimmer) still gets turned on; no answer at all is a real failure.
                    if (e.code == TpLinkClient.ERR_HTTP) throw e
                }
            }
            c.setOn(true)
        } else {
            c.setOn(false)
            if (full) {
                try {
                    c.presetBrightnessWhileOff(100)
                } catch (_: TpLinkException) {
                }
            }
        }
    }

    /**
     * Runs [block] against [sw], up to 3 times (2 s, then 5 s apart). Every command used here can safely be sent again. Before the
     * last try the switch is looked for again, in case its address changed. Returns null when done, else why not.
     */
    private fun attempt(sw: LegacySwitch, block: (LegacyKasaClient) -> Unit): String? {
        var target = sw
        var why = "no answer"
        for (i in 0 until 3) {
            try {
                block(LegacyKasaClient(target.ip))
                return null
            } catch (e: TpLinkException) {
                why = e.message ?: "failed"
            } catch (e: IllegalArgumentException) {
                return e.message ?: "invalid"
            }
            if (i == 2) break
            Thread.sleep(if (i == 0) 2_000L else 5_000L)
            if (i == 1) rediscovered(target)?.let { target = it }
        }
        return why
    }

    /** Looks for [sw] by its MAC address (at most every 10 minutes); saves and returns it when its address changed. */
    private fun rediscovered(sw: LegacySwitch): LegacySwitch? {
        val now = System.currentTimeMillis()
        if (now - lastRediscover < REDISCOVER_MS) return null
        lastRediscover = now
        val found = try { discoverBlocking() } catch (_: Exception) { emptyList() }
        val n = found.firstOrNull { it.id == sw.id } ?: return null
        if (n.ip == sw.ip) return null
        SmartLightStore.update { c -> c.copy(switches = c.switches.map { if (it.id == n.id) it.copy(ip = n.ip) else it }) }
        SmartLightStore.appendLog("${sw.name} moved from ${sw.ip} to ${n.ip}")
        return n
    }

    // ------------------------------------------------------------------ from the screen

    /** Turns [sw] on (at [level], or its current level when null) or off now. */
    suspend fun manual(sw: LegacySwitch, on: Boolean, level: Int?): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val full = SmartLightStore.config.value.fallbackFull
            val err = attempt(sw) { c -> perform(c, on, level, full && !on) }
            if (err == null) "${sw.name}: " + (if (on) "on" + (level?.let { " $it%" } ?: "") else "off") else "${sw.name}: $err"
        }
    }

    /** What the switch says about itself: on/off, level, firmware, its clock and its rules. */
    suspend fun check(sw: LegacySwitch): String = withContext(Dispatchers.IO) {
        try {
            val c = LegacyKasaClient(sw.ip)
            val sys = c.sysinfo()
            val state = if (sys.optInt("relay_state", 0) != 0) "on" else "off"
            val level = if (LegacyInfo.isDimmer(sys)) " at ${sys.optInt("brightness")}%" else ""
            val clock = try { c.clock().format(clockF).lowercase() } catch (_: TpLinkException) { "unknown" }
            val rules = c.rules()
            val ours = rules.list.count { BackupDiff.isBackup(it) }
            "${sw.name}: $state$level \u00B7 ${sys.optString("model")} firmware ${sys.optString("sw_ver")} \u00B7 its clock $clock " +
                "(tablet ${LocalDateTime.now().format(clockF).lowercase()}) \u00B7 ${rules.list.size} rule(s) on it, $ours CamDeck backup" +
                if (!rules.enabled && rules.list.isNotEmpty()) " \u00B7 its schedule is switched off as a whole" else ""
        } catch (e: TpLinkException) {
            "${sw.name}: ${e.message}"
        }
    }

    /** Asks the switch at [ip] who it is. */
    suspend fun probe(ip: String): LegacySwitch = withContext(Dispatchers.IO) {
        val sys = LegacyKasaClient(ip).sysinfo()
        LegacyInfo.switchOf(sys, ip) ?: throw TpLinkException("The device at $ip answered but didn't give a MAC address")
    }

    /** Switches that answer the legacy discovery broadcast on this network (and the one set to search in Shabbos lighting). */
    suspend fun discover(): List<LegacySwitch> = withContext(Dispatchers.IO) { discoverBlocking() }

    private fun discoverBlocking(): List<LegacySwitch> {
        val found = LinkedHashMap<String, LegacySwitch>()
        val body = LegacyCodec.encrypt("{\"system\":{\"get_sysinfo\":{}}}".toByteArray(Charsets.UTF_8))
        val targets = LinkedHashSet<String>()
        targets += "255.255.255.255"
        LightSync.ownSubnet()?.let { targets += "$it.255" }
        LightStore.scanSubnet().takeIf { it.isNotBlank() }?.let { targets += "$it.255" }
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = 400
            val buf = ByteArray(8192)
            for (round in 0 until 2) {
                for (t in targets) {
                    try {
                        s.send(DatagramPacket(body, body.size, InetAddress.getByName(t), LegacyKasaClient.PORT))
                    } catch (_: Exception) {
                    }
                }
                val until = System.currentTimeMillis() + 1_500L
                while (System.currentTimeMillis() < until) {
                    val p = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(p)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val ip = p.address?.hostAddress ?: continue
                    try {
                        val text = String(LegacyCodec.decrypt(p.data.copyOf(p.length)), Charsets.UTF_8)
                        val sys = LegacyInfo.sysinfoOfReply(JSONObject(text))
                        if (sys != null) LegacyInfo.switchOf(sys, ip)?.let { found[it.id] = it }
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return found.values.toList()
    }

    // ------------------------------------------------------------------ backup rules in the switches

    /** Writes the backup rules into every switch (add, read back, then delete old ones) and reports per switch. */
    suspend fun writeBackups(): String = withContext(Dispatchers.IO) {
        mutex.withLock { writeBackupsLocked() }
    }

    private fun writeBackupsLocked(): String {
        if (locked()) return "Shabbos / Yom Tov is close or here: nothing is written into the switches until after it."
        val cfg = SmartLightStore.config.value
        val minutes = candleMinutes()
        val needsCandles = cfg.rules.any { it.enabled && it.backup && it.time.base == TimeBase.CANDLES }
        if (minutes == null && needsCandles) return "Set your town in Settings \u2192 Weather first: candle lighting needs it."
        val plan = RuleCompiler.backups(cfg.rules, minutes ?: 0)
        val today = LocalDate.now()
        val lines = ArrayList<String>()
        for (sw in cfg.switches) {
            val want = BackupDiff.wanted(plan.rules.filter { it.deviceId == sw.id }, today)
            lines += try {
                syncBackups(sw, want)
            } catch (e: TpLinkException) {
                "${sw.name}: ${e.message}"
            } catch (e: RuntimeException) {
                "${sw.name}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        plan.cannot.forEach { lines += "Not in the switches: $it" }
        lines.forEach { SmartLightStore.appendLog("Backup: $it") }
        return lines.joinToString("\n").ifBlank { "No switches." }
    }

    private fun syncBackups(sw: LegacySwitch, want: List<JSONObject>): String {
        val c = LegacyKasaClient(sw.ip)
        val d = BackupDiff.diff(want, c.rules().list)
        for (r in d.add) {
            try {
                c.addRule(r)
            } catch (e: TpLinkException) {
                // A lost answer: the rule may be there. The read-back below decides; sending it again could make two.
                if (e.code != TpLinkClient.ERR_AMBIGUOUS) throw e
            }
        }
        val after1 = c.rules()
        val missing = BackupDiff.missing(want, after1.list)
        // Old rules are deleted only once the new ones are confirmed, so a failure never leaves the switch with none.
        if (missing.isEmpty()) for (id in d.delete) c.deleteRule(id)
        val after = c.rules()
        val extra = after.list.count { BackupDiff.isBackup(it) } - want.size
        return buildString {
            append(sw.name).append(": ")
            append(if (missing.isEmpty()) "${want.size} backup rule(s) in the switch \u2713" else "${missing.size} of ${want.size} backup rule(s) missing after writing; old ones kept")
            if (missing.isEmpty() && d.delete.isNotEmpty()) append(", ${d.delete.size} old one(s) removed")
            if (extra > 0) append(", $extra extra (press again to tidy up)")
            if (!after.enabled && want.isNotEmpty()) append(". The switch's schedule is switched off as a whole, so its rules won't run; turn it on in the Kasa app")
        }
    }

    /** Deletes CamDeck's backup rules (only those) from [sw]. */
    suspend fun removeBackups(sw: LegacySwitch): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val c = LegacyKasaClient(sw.ip)
                val ids = c.rules().list.filter { BackupDiff.isBackup(it) }.map { it.optString("id") }.filter { it.isNotBlank() }
                ids.forEach { c.deleteRule(it) }
                val left = c.rules().list.count { BackupDiff.isBackup(it) }
                (if (left == 0) "${sw.name}: ${ids.size} backup rule(s) removed" else "${sw.name}: $left backup rule(s) still there").also {
                    SmartLightStore.appendLog(it)
                }
            } catch (e: TpLinkException) {
                "${sw.name}: ${e.message}"
            }
        }
    }
}
