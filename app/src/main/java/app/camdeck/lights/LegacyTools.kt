package app.camdeck.lights

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Hands-on tools for one legacy (port 9999) switch, used by the lighting screen in rules mode.
 *
 * Reading is always allowed ([check], [dump]). Anything that writes to a switch or switches a light ([setPower], [clearDevice],
 * [forget]) is refused inside the Shabbos / Yom Tov window ([LightPlanner.locked]): CamDeck writes nothing to the switches and
 * switches no light then, whoever presses the button. The refusal is the exception's message, which the screen shows.
 */
object LegacyTools {
    private val CLOCK = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US)

    /** What to tell the user when a change is refused because [locked] (pure, unit-tested); null when it is allowed. */
    internal fun lockRefusal(locked: Boolean): String? =
        if (locked) {
            "Not now: Shabbos / Yom Tov is in progress (or about to start), and CamDeck doesn't write to the switches or switch the lights then. Try again after it ends."
        } else {
            null
        }

    /** Throws the refusal when the Shabbos / Yom Tov window is on. */
    private fun requireNotLocked() {
        lockRefusal(LightSync.planner().locked(LocalDateTime.now()))?.let { throw TpLinkException(it) }
    }

    /** "Connected to Landing (HS220 hardware 3.0, firmware 1.0.11). It's off. ..." */
    suspend fun check(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val c = LegacyKasaClient(dev.ip)
        val i = c.sysinfo()
        val state = if (i.optInt("relay_state", 0) != 0) "on at ${i.optInt("brightness")}%" else "off"
        val rules = c.rules()
        val mine = rules.list.count { LegacyRules.isOwned(it) }
        val clock = try { c.clock().format(CLOCK) } catch (e: Exception) { "unreadable" }
        "Connected to ${i.optString("alias").ifBlank { dev.name }} (${i.optString("model")} hardware ${i.optString("hw_ver")}, " +
            "firmware ${i.optString("sw_ver").substringBefore(' ')}). It's $state. ${rules.list.size} rule(s) on it, $mine of them CamDeck's; " +
            "schedules ${if (rules.enabled) "on" else "OFF"}. Its clock says $clock."
    }

    /**
     * Turns the light on at [brightness] or off. The level is set first: on an off light that doesn't turn it on (measured), so the
     * light comes straight up at the new level instead of flashing at the old one. Refused inside the Shabbos / Yom Tov window.
     */
    suspend fun setPower(dev: LightDevice, on: Boolean, brightness: Int): String = withContext(Dispatchers.IO) {
        requireNotLocked()
        val c = LegacyKasaClient(dev.ip)
        val b = brightness.coerceIn(1, 100)
        if (on) {
            c.setBrightness(b)
            c.setOn(true)
            "Turned on at $b%."
        } else {
            c.setOn(false)
            "Turned off."
        }
    }

    /** Every rule on the switch, CamDeck's and others', one per line, then the raw list. Read only. */
    suspend fun dump(dev: LightDevice): String = withContext(Dispatchers.IO) {
        val r = LegacyKasaClient(dev.ip).rules()
        val days = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        buildString {
            append("${r.list.size} rule(s) \u00B7 schedules ${if (r.enabled) "ON" else "OFF"} on the switch\n")
            r.list.forEach { o ->
                val who = if (LegacyRules.isOwned(o)) "CamDeck" else "other app"
                val m = o.optInt("smin")
                val time = when (o.optInt("stime_opt")) {
                    1 -> "sunrise ${o.optInt("soffset")} min"
                    2 -> "sunset ${o.optInt("soffset")} min"
                    else -> "%d:%02d".format(m / 60, m % 60)
                }
                val wd = o.optJSONArray("wday")
                val dayText = if (o.optInt("repeat") == 0) "once ${o.optInt("year")}-${o.optInt("month")}-${o.optInt("day")}"
                else days.indices.filter { wd != null && wd.optInt(it) == 1 }.joinToString(",") { days[it] }
                val act = if (o.optInt("sact") == 1) "on" else "off"
                append("\u2022 $time $dayText \u2192 $act${if (o.optInt("enable") == 1) "" else " (done/disabled)"}  [$who] ${o.optString("name")}\n")
            }
            append("\nRaw:\n")
            r.list.forEach { append(it.toString(2)).append('\n') }
        }
    }

    /**
     * Deletes every CamDeck rule (name starts with camdeck:) from the switch and checks they are gone. Waits for a sync that is writing
     * to finish first ([RuleSync.exclusive]), so the sync can't put rules back in between. Refused inside the Shabbos / Yom Tov window.
     */
    suspend fun clearDevice(dev: LightDevice): String = withContext(Dispatchers.IO) {
        requireNotLocked()
        RuleSync.exclusive {
            val c = LegacyKasaClient(dev.ip)
            var removed = 0
            for (round in 0 until 3) {
                val mine = c.rules().list.filter { LegacyRules.isOwned(it) && it.optString("id").isNotBlank() }
                if (mine.isEmpty()) break
                for (r in mine) {
                    try {
                        c.deleteRule(r.optString("id"))
                        removed++
                    } catch (e: TpLinkException) {
                        if (e.code != TpLinkClient.ERR_AMBIGUOUS) throw e
                    }
                }
            }
            val still = c.rules().list.count { LegacyRules.isOwned(it) }
            if (still > 0) throw TpLinkException("$still CamDeck rule(s) are still on ${dev.name}.")
            LightStore.appendLog("Removed CamDeck's rules from ${dev.name}")
            "Removed $removed CamDeck rule(s) from ${dev.name}."
        }
    }

    /**
     * Takes [dev] off CamDeck's list first, so a sync that is running stops writing to it ([RuleSync] checks the list before every
     * write), and takes it out of every rule; then removes CamDeck's rules from the switch. Throws when they couldn't all be removed;
     * the switch is off the list either way. Inside the Shabbos / Yom Tov window it is refused before anything is changed, so a
     * switch is never left off the list with its rules still on it.
     */
    suspend fun forget(dev: LightDevice): String {
        withContext(Dispatchers.IO) { requireNotLocked() }
        LightStore.update { c -> c.copy(devices = c.devices.filter { it.id != dev.id }) }
        LightStore.updateRules { l -> l.map { r -> r.copy(actions = r.actions.filter { it.deviceId != dev.id }) } }
        return clearDevice(dev)
    }
}
