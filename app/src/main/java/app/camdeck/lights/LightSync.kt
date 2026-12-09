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
    val warnings: List<String> = emptyList(),
    val used: Int = 0,
    val max: Int = 0,
)

data class SyncReport(val at: Long, val ok: Boolean, val summary: String, val devices: Map<String, DeviceReport> = emptyMap())

/**
 * Keeps the schedules on the switches matching the plan.
 *
 * How the rules live on a switch: these switches only keep weekly rules ("every Friday at 9:30 pm");
 * a rule for one particular date isn't possible (the device ignores the date). So CamDeck keeps,
 * on each switch, exactly the events of the coming 7 days, one weekly rule each:
 *  - Shabbos: the rules repeat every week by themselves. CamDeck refreshes the times each week as
 *    sunset moves; if the tablet is off, last week's times keep running (a minute or two off).
 *  - Yom Tov: its rules are written in the week before and taken off again after it. If the tablet
 *    is off for the whole week after Yom Tov, a weekday Yom Tov's rules would run again the next
 *    week on that weekday, so the screen warns about that.
 *
 * Writes happen after every change to the plan, every 3 hours, and never from half an hour before
 * candle lighting until after Shabbos / Yom Tov. After writing, every rule is read back from the
 * switch and checked. Only rules CamDeck wrote are ever changed or removed.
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
    @Volatile private var started = false

    private const val NO_BRIGHTNESS = "This switch didn't take a brightness in its schedule, so it turns on at its last brightness."

    fun start(context: Context) {
        LightStore.init(context)
        if (started) return
        started = true
        scope.launch {
            delay(30_000)
            while (true) {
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
            r
        } finally {
            _busy.value = false
        }
    }

    private fun doSync(): SyncReport {
        val cfg = LightStore.config.value
        val now = System.currentTimeMillis()
        if (!cfg.enabled) return SyncReport(now, true, "Off. CamDeck isn't changing the switches (whatever it wrote before stays on them).")
        if (cfg.devices.isEmpty()) return SyncReport(now, false, "No switches added yet.")
        val pw = LightStore.password()
        if (cfg.email.isBlank() || pw.isBlank()) return SyncReport(now, false, "Enter the Kasa email and password first.")
        val planner = planner()
        if (!planner.hasLocation && cfg.steps.any { it.anchor != Anchor.CLOCK }) {
            return SyncReport(now, false, "Set your town in Settings \u2192 Weather, so CamDeck can work out the zmanim.")
        }
        val ldt = LocalDateTime.now()
        if (planner.locked(ldt)) {
            val prev = _report.value
            return SyncReport(now, prev?.ok ?: LightStore.lastOk(), "Resting over Shabbos / Yom Tov: nothing is written to the switches until it's over.", prev?.devices ?: emptyMap())
        }
        val events = planner.events(cfg, ldt, ldt.plusDays(7))
        val reports = LinkedHashMap<String, DeviceReport>()
        for (dev in cfg.devices) reports[dev.id] = syncDevice(dev, cfg.email, pw, events.filter { it.deviceId == dev.id })
        val bad = reports.values.count { !it.ok }
        val summary = if (bad == 0) {
            "Ready \u2713 All ${reports.size} switches hold the next 7 days and were checked."
        } else {
            "$bad of ${reports.size} switches need attention."
        }
        EventLog.log("Lights", summary)
        return SyncReport(now, bad == 0, summary, reports)
    }

    private fun syncDevice(dev: LightDevice, email: String, pw: String, events: List<PlannedEvent>): DeviceReport {
        val want = LinkedHashMap<RuleSig, PlannedEvent>()
        for (e in events) want.putIfAbsent(RuleSig(dayBit(e.at.dayOfWeek), e.at.hour * 60 + e.at.minute, e.on, e.brightness), e)
        val planned = want.values.map { describe(it) }
        return try {
            val c = client(dev.ip, email, pw)
            val warnings = ArrayList<String>()
            clockCheck(c)?.let { warnings += it }
            val before = readRules(c)
            val present = before.rules.map { it.optString("id") }.filter { it.isNotBlank() }.toSet()
            var owned: Set<String> = LightStore.owned(dev.id).intersect(present)
            val ours = before.rules.filter { it.optString("id") in owned }
            val leftover = ours.toMutableList()
            val missing = ArrayList<RuleSig>()
            for (sig in want.keys) {
                val m = leftover.firstOrNull { r -> r.optBoolean("enable", true) && sigOf(r)?.let { same(it, sig) } == true }
                if (m != null) leftover.remove(m) else missing += sig
            }
            val needed = before.rules.size - leftover.size + missing.size
            if (needed > before.max) {
                return DeviceReport(
                    dev.id, false,
                    "Not enough room: this switch holds ${before.max} schedules and would need $needed. Delete some schedules in the Kasa app.",
                    planned, warnings, before.rules.size, before.max
                )
            }
            if (leftover.isNotEmpty()) {
                val list = JSONArray()
                leftover.forEach { list.put(JSONObject().put("id", it.optString("id"))) }
                c.call("remove_schedule_rules", JSONObject().put("remove_all", false).put("rule_list", list))
                owned = owned - leftover.map { it.optString("id") }.toSet()
                LightStore.setOwned(dev.id, owned)
            }
            for (sig in missing) {
                val id = addRule(c, sig, warnings, once = false)
                owned = owned + id
                LightStore.setOwned(dev.id, owned)
            }
            // Read everything back and check it against the plan.
            val check = readRules(c)
            val ids = check.rules.map { it.optString("id") }.toSet()
            owned = owned.intersect(ids)
            LightStore.setOwned(dev.id, owned)
            val mine = check.rules.filter { it.optString("id") in owned }
            val notFound = want.keys.filter { sig -> mine.none { r -> r.optBoolean("enable", true) && sigOf(r)?.let { same(it, sig) } == true } }
            if (!check.enabled && mine.isNotEmpty()) warnings += "Schedules are switched off on this switch. Turn Schedule on for it in the Kasa app."
            when {
                notFound.isNotEmpty() -> DeviceReport(dev.id, false, "Written, but ${notFound.size} rule(s) didn't read back right.", planned, warnings, check.rules.size, check.max)
                want.isEmpty() -> DeviceReport(dev.id, true, "Nothing planned for it in the next 7 days.", planned, warnings, check.rules.size, check.max)
                else -> DeviceReport(dev.id, true, "\u2713 ${want.size} rule(s) on the switch, checked.", planned, warnings, check.rules.size, check.max)
            }
        } catch (e: TpLinkException) {
            DeviceReport(dev.id, false, e.message ?: "Error", planned)
        } catch (e: Exception) {
            DeviceReport(dev.id, false, "Couldn't reach it at ${dev.ip}: ${e.message ?: e.javaClass.simpleName}", planned)
        }
    }

    // ------------------------------------------------------------------ rules on the switch

    private data class DeviceRules(val rules: List<JSONObject>, val max: Int, val enabled: Boolean)

    private fun readRules(c: TpLinkClient): DeviceRules {
        val all = ArrayList<JSONObject>()
        var max = 32
        var enabled = true
        var start = 0
        for (guard in 0 until 10) {
            val r = c.call("get_schedule_rules", JSONObject().put("start_index", start))
            max = r.optInt("schedule_rule_max_count", max)
            enabled = r.optBoolean("enable", true)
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

    /** Adds a rule and returns the id the switch gave it. Retries without brightness if the switch refuses it. */
    private fun addRule(c: TpLinkClient, sig: RuleSig, warnings: MutableList<String>, once: Boolean): String {
        val beforeIds = readRules(c).rules.map { it.optString("id") }.toSet()
        val r = try {
            c.call("add_schedule_rule", ruleJson(sig, once))
        } catch (e: TpLinkException) {
            if (e.code == -1008 && sig.brightness > 0) {
                if (NO_BRIGHTNESS !in warnings) warnings += NO_BRIGHTNESS
                c.call("add_schedule_rule", ruleJson(sig.copy(brightness = 0), once))
            } else {
                throw e
            }
        }
        val id = r.optString("id")
        if (id.isNotBlank()) return id
        return readRules(c).rules.map { it.optString("id") }.firstOrNull { it.isNotBlank() && it !in beforeIds }
            ?: throw TpLinkException("The switch didn't say which rule it saved")
    }

    private fun sigOf(o: JSONObject): RuleSig? {
        if (o.optString("mode") != "repeat" || o.optString("s_type", "normal") != "normal") return null
        val ds = o.optJSONObject("desired_states")
        val on = if (ds != null && ds.has("on")) ds.optBoolean("on") else o.optString("s_action") == "on"
        return RuleSig(o.optInt("week_day"), o.optInt("s_min"), on, ds?.optInt("brightness", 0) ?: 0)
    }

    /** Same day, minute and on/off; brightness too when both sides have one. */
    private fun same(dev: RuleSig, want: RuleSig): Boolean =
        dev.dayBit == want.dayBit && dev.minute == want.minute && dev.on == want.on &&
            (want.brightness == 0 || dev.brightness == 0 || dev.brightness == want.brightness)

    private fun clockCheck(c: TpLinkClient): String? = try {
        val t = c.call("get_device_time")
        val ts = t.optLong("timestamp", 0L) * 1000L
        val drift = abs(ts - System.currentTimeMillis())
        // time_diff is the standard-time offset in minutes (no daylight saving), e.g. -300 for New York.
        val diff = if (t.has("time_diff")) t.optInt("time_diff") else null
        val tablet = TimeZone.getDefault().rawOffset / 60_000
        when {
            ts > 0 && drift > 3 * 60_000L -> "This switch's clock is ${drift / 60_000} min off. It sets its clock from the internet; check it's online."
            diff != null && diff != tablet -> "This switch is set to another time zone (${t.optString("region")}). Fix it in the Kasa app: Me \u2192 Settings \u2192 Location and Time."
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------------ connections, finding, testing

    private fun client(ip: String, email: String, pw: String): TpLinkClient {
        val key = "$ip|$email|${pw.hashCode()}"
        return synchronized(clients) { clients.getOrPut(key) { TpLinkClient(ip, email, pw) } }
    }

    private fun clientFor(dev: LightDevice): TpLinkClient {
        val cfg = LightStore.config.value
        val pw = LightStore.password()
        if (cfg.email.isBlank() || pw.isBlank()) throw TpLinkException("Enter the Kasa email and password first.")
        return client(dev.ip, cfg.email, pw)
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
        val pw = LightStore.password()
        if (cfg.email.isBlank() || pw.isBlank()) throw TpLinkException("Enter the Kasa email and password first.")
        deviceFrom(ip, client(ip, cfg.email, pw).call("get_device_info"))
    }

    /**
     * Looks for Kasa / Tapo devices on the tablet's Wi-Fi: every address in its /24 network with
     * port 80 open is asked, with the Kasa login, what it is.
     */
    suspend fun scan(progress: (String) -> Unit): List<LightDevice> = withContext(Dispatchers.IO) {
        val cfg = LightStore.config.value
        val pw = LightStore.password()
        if (cfg.email.isBlank() || pw.isBlank()) throw TpLinkException("Enter the Kasa email and password first.")
        val prefix = subnetPrefix() ?: throw TpLinkException("The tablet doesn't seem to be on Wi-Fi.")
        progress("Looking around $prefix.1\u2013254 \u2026")
        val gate = Semaphore(48)
        val open = (1..254).map { i ->
            async { gate.withPermit { val ip = "$prefix.$i"; if (portOpen(ip)) ip else null } }
        }.awaitAll().filterNotNull()
        progress("Asking ${open.size} devices what they are \u2026")
        val gate2 = Semaphore(6)
        var loginRefused = 0
        val found = open.map { ip ->
            async {
                gate2.withPermit {
                    try {
                        deviceFrom(ip, client(ip, cfg.email, pw).call("get_device_info"))
                    } catch (e: TpLinkException) {
                        if (e.code == TpLinkClient.ERR_LOGIN) synchronized(this@LightSync) { loginRefused++ }
                        null
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()
        if (found.isEmpty() && loginRefused > 0) {
            throw TpLinkException("Found $loginRefused TP-Link device(s), but they didn't accept the Kasa email or password.")
        }
        found
    }

    private fun portOpen(ip: String): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, 80), 400) }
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

    /** "Connected to Dining Middle (HS220, firmware 1.0.10). It's off." */
    suspend fun connectTest(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val info = clientFor(dev).call("get_device_info")
        val state = if (info.optBoolean("device_on")) "on at ${info.optInt("brightness")}%" else "off"
        "Connected to ${nick(info).ifBlank { dev.name }} (${info.optString("model")}, firmware ${info.optString("fw_ver").substringBefore(' ')}). It's $state."
    }

    suspend fun setPower(dev: LightDevice, on: Boolean, brightness: Int): String = withContext(Dispatchers.IO) {
        val p = JSONObject().put("device_on", on)
        if (on) p.put("brightness", brightness.coerceIn(1, 100))
        clientFor(dev).call("set_device_info", p)
        if (on) "Turned on at ${brightness.coerceIn(1, 100)}%." else "Turned off."
    }

    /**
     * Saves two one-time rules on the switch (on in about 2 minutes, off 2 minutes after), reads
     * them back, and removes them again about 7 minutes later.
     */
    suspend fun scheduleTest(dev: LightDevice, brightness: Int): String = withContext(Dispatchers.IO) {
        val c = clientFor(dev)
        val now = LocalDateTime.now()
        val onAt = now.plusMinutes(2)
        val offAt = now.plusMinutes(4)
        val onSig = RuleSig(0, onAt.hour * 60 + onAt.minute, true, brightness.coerceIn(1, 100))
        val offSig = RuleSig(0, offAt.hour * 60 + offAt.minute, false, 0)
        val warnings = ArrayList<String>()
        val ids = listOf(addRule(c, onSig, warnings, once = true), addRule(c, offSig, warnings, once = true))
        LightStore.setTestIds(dev.id, LightStore.testIds(dev.id) + ids)
        val back = readRules(c).rules.filter { it.optString("id") in ids }
        val okOn = back.any { it.optInt("s_min") == onSig.minute && it.optJSONObject("desired_states")?.optBoolean("on") == true }
        val okOff = back.any { it.optInt("s_min") == offSig.minute && it.optJSONObject("desired_states")?.optBoolean("on") == false }
        scope.launch {
            delay(7 * 60_000L)
            try { removeTestRules(dev) } catch (_: Exception) {}
        }
        val f = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        buildString {
            append("Saved on the switch: on at ${onAt.format(f)} (${onSig.brightness}%), off at ${offAt.format(f)}. ")
            append(if (okOn && okOff) "Read back \u2713. " else "Couldn't read both back, so this may not work. ")
            append("Now close CamDeck or unplug the router and watch the light. CamDeck removes the test rules in about 7 minutes.")
            warnings.forEach { append("\n\u26A0 ").append(it) }
        }
    }

    suspend fun removeTestRules(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val ids = LightStore.testIds(dev.id)
        if (ids.isEmpty()) return@withContext "No test rules on this switch."
        val c = clientFor(dev)
        val present = readRules(c).rules.map { it.optString("id") }.toSet()
        val gone = ids.filter { it in present }
        if (gone.isNotEmpty()) {
            val list = JSONArray()
            gone.forEach { list.put(JSONObject().put("id", it)) }
            c.call("remove_schedule_rules", JSONObject().put("remove_all", false).put("rule_list", list))
        }
        LightStore.setTestIds(dev.id, emptySet())
        "Test rules removed."
    }

    /** Removes every rule CamDeck wrote on [dev] (the Kasa app's own schedules stay). */
    suspend fun clearDevice(dev: LightDevice): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val c = clientFor(dev)
            val owned = LightStore.owned(dev.id) + LightStore.testIds(dev.id)
            val present = readRules(c).rules.map { it.optString("id") }.toSet()
            val gone = owned.filter { it in present }
            if (gone.isNotEmpty()) {
                val list = JSONArray()
                gone.forEach { list.put(JSONObject().put("id", it)) }
                c.call("remove_schedule_rules", JSONObject().put("remove_all", false).put("rule_list", list))
            }
            LightStore.setOwned(dev.id, emptySet())
            LightStore.setTestIds(dev.id, emptySet())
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
