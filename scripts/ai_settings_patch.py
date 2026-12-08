#!/usr/bin/env python3
"""One-time patch: AI & API keys section, backup-key failover, scan limits, AI bug fixes.

Every replacement must match exactly once, or the script stops without writing anything, so a
file can never be left half-patched. A file that already contains its sentinel is skipped.
"""
import sys
from pathlib import Path

BASE = Path("app/src/main/java/app/camdeck")


def splice(text, start, end, new, label):
    """Replaces everything from [start] up to (not including) [end]."""
    if text.count(start) != 1:
        raise SystemExit(f"{label}: start marker found {text.count(start)} times")
    if text.count(end) != 1:
        raise SystemExit(f"{label}: end marker found {text.count(end)} times")
    a = text.index(start)
    b = text.index(end)
    if b <= a:
        raise SystemExit(f"{label}: end marker before start marker")
    return text[:a] + new + text[b:]


def sub(text, old, new, label):
    n = text.count(old)
    if n != 1:
        raise SystemExit(f"{label}: expected 1 match, found {n}")
    return text.replace(old, new)


def tail(text, start, new, label):
    """Replaces everything from [start] to the end of the file."""
    if text.count(start) != 1:
        raise SystemExit(f"{label}: start marker found {text.count(start)} times")
    return text[: text.index(start)] + new


results = {}

# ======================================================================== InviteScanner.kt
p = BASE / "info/InviteScanner.kt"
t = p.read_text(encoding="utf-8")
if "AiKeys.routes(s)" not in t:
    t = sub(t, "import app.camdeck.data.AppSettings\n",
            "import app.camdeck.data.AiKeys\nimport app.camdeck.data.AiUsage\nimport app.camdeck.data.AppSettings\n", "IS imports")
    t = sub(t, "import javax.net.ssl.SSLException\n",
            "import javax.net.ssl.SSLException\nimport kotlin.coroutines.cancellation.CancellationException\n", "IS import cancel")
    t = sub(t, r'''    private var started = 0L
    private var secret = ""

    private fun scrub(text: String, key: String = secret): String = if (key.length >= 6) text.replace(key, "***") else text

    private fun begin(key: String) {
        secret = key
        started = System.currentTimeMillis()
        _lastLog.value = emptyList()
    }
''', r'''    private var started = 0L
    @Volatile private var secrets: List<String> = emptyList()

    /**
     * Removes every key in use (main and backups) from [text]. Before, only the key of the current
     * request was removed, so an error quoting another key could have reached the log.
     */
    private fun scrub(text: String): String = secrets.fold(text) { acc, k -> if (k.length >= 6) acc.replace(k, "***") else acc }

    private fun begin(keys: List<String>) {
        secrets = keys.map { it.trim() }.filter { it.length >= 6 }.distinct()
        started = System.currentTimeMillis()
        _lastLog.value = emptyList()
    }
''', "IS scrub")
    t = sub(t, r'''    private fun modelOf(s: AppSettings) = s.visionModel.trim().ifBlank { s.visionProvider.defaultModel }''',
            r'''    // A Gemini model name copied as "models/gemini-..." used to become ".../models/models/..." (404).
    private fun modelOf(s: AppSettings) = s.visionModel.trim().removePrefix("models/").ifBlank { s.visionProvider.defaultModel }''',
            "IS modelOf")
    t = splice(t, "    suspend fun scan(context: Context, uri: Uri, s: AppSettings, defaultDay: LocalDate?): ScanResult {",
               "    // ------------------------------------------------------------ checking the key", r'''    /**
     * Reads one invitation. The photo is prepared once, then sent to the main AI service and, if
     * that fails, to each backup key in order (Settings -> AI & API keys) until one answers.
     *
     * The scan is taken from the daily / monthly limit before anything is sent and given back when
     * no service answered. Cancelling (leaving the screen) now stops the scan instead of being
     * reported as an error, and the stored photo is removed.
     */
    suspend fun scan(context: Context, uri: Uri, s: AppSettings, defaultDay: LocalDate?): ScanResult {
        val routes = AiKeys.routes(s)
        begin(AiKeys.secrets(s))
        if (routes.isEmpty()) throw ScanException("No API key set. Add one in Settings \u2192 AI & API keys.")
        AiUsage.reserve()?.let { why ->
            step("Not sent: $why")
            throw ScanException(why)
        }
        var answered = false
        try {
            step("Scan started. Order: " + routes.joinToString(" \u2192 ") { it.toString() })
            withContext(Dispatchers.IO) { cleanupOrphans(context) }
            val id = UUID.randomUUID().toString()
            val (stored, sendBytes) = try {
                withContext(Dispatchers.IO) { prepareImage(context, uri, id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                step("Photo couldn't be prepared: ${e.message ?: e.javaClass.simpleName}")
                throw if (e is ScanException) e else ScanException("The photo couldn't be read: ${e.message ?: e.javaClass.simpleName}")
            }
            step("Photo ready: ${sendBytes.size / 1024} KB sent, copy kept as ${stored.name}")
            try {
                val failures = mutableListOf<String>()
                for ((i, r) in routes.withIndex()) {
                    val isLast = i == routes.lastIndex
                    val resting = AiKeys.restingFor(r)
                    if (resting != null && !isLast) {
                        step("Skipping ${r.name} ($resting)")
                        failures += "${r.name}: skipped ($resting)"
                        continue
                    }
                    val rs = r.applyTo(s)
                    step("Trying $r")
                    val text = try {
                        // With backups left, a busy or failing service is skipped at once instead of retried.
                        callModel(rs, r.key, sendBytes, retrySame = isLast)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is HttpException && e.body.isNotBlank()) step("Server reply: ${e.body.replace(Regex("\\s+"), " ").take(400)}")
                        val msg = friendly(e, rs)
                        step("${r.name} failed: $msg")
                        AiKeys.markFailed(r, e)
                        failures += "${r.name} (${r.provider.label}): $msg"
                        continue
                    }
                    answered = true
                    step("Answer received from ${r.name}: ${text.length} characters")
                    val json = extractJson(text)
                    if (json == null) {
                        step("Answer wasn't JSON. Start of answer: ${text.replace(Regex("\\s+"), " ").take(300)}")
                        failures += "${r.name} (${r.provider.label}): the answer couldn't be read"
                        continue
                    }
                    AiKeys.markOk(r)
                    val result = resolve(json, s, defaultDay, id, stored)
                    step("Done via ${r.name}: \u201C${result.draft.title}\u201D on ${result.draft.date}, ${result.review.size} item(s) to check")
                    return result
                }
                throw ScanException(
                    if (routes.size == 1) scrub(failures.firstOrNull()?.substringAfter(": ") ?: "The scan failed.")
                    else scrub("No AI service could read it:\n" + failures.joinToString("\n") { "\u2022 $it" }) +
                        "\nTry again, or enter the event by hand."
                )
            } catch (e: CancellationException) {
                stored.delete()
                throw e
            } catch (e: Exception) {
                stored.delete()
                if (e is ScanException) throw e
                val msg = scrub(e.message ?: e.javaClass.simpleName)
                step("Failed: $msg")
                throw ScanException(msg)
            }
        } finally {
            if (!answered) AiUsage.refund()
        }
    }

''', "IS scan")
    t = sub(t, r'''        val key = s.visionKey.trim()
        begin(key)
        if (key.isEmpty() && s.visionProvider != VisionProvider.OPENROUTER) throw ScanException("No API key set.")''',
            r'''        val key = s.visionKey.trim()
        begin(AiKeys.secrets(s))
        if (key.isEmpty() && s.visionProvider != VisionProvider.OPENROUTER) throw ScanException("No API key set.")''',
            "IS listModels begin")
    t = sub(t, "            throw ScanException(scrub(msg, key))\n", "            throw ScanException(scrub(msg))\n", "IS listModels scrub")
    t = sub(t, '''!it.contains("search") }''', '''!it.contains("search") && !it.contains("moderation") }''', "IS openai filter")
    t = sub(t, "    private suspend fun callModel(s: AppSettings, key: String, jpeg: ByteArray): String {",
            "    private suspend fun callModel(s: AppSettings, key: String, jpeg: ByteArray, retrySame: Boolean): String {",
            "IS callModel sig")
    t = sub(t, "                if (attempt >= 2 || !retryable) throw e\n",
            "                if (attempt >= 2 || !retryable || !retrySame) throw e\n", "IS callModel retry")
    results[p] = t

# ======================================================================== TorahBits.kt
p = BASE / "info/TorahBits.kt"
t = p.read_text(encoding="utf-8")
if "AiKeys.routes(s)" not in t:
    t = sub(t, "import app.camdeck.data.AppSettings\n", "import app.camdeck.data.AiKeys\nimport app.camdeck.data.AppSettings\n", "TB imports")
    t = sub(t, "import java.util.Locale\n", "import java.util.Locale\nimport kotlin.coroutines.cancellation.CancellationException\n", "TB import cancel")
    t = sub(t, r'''    private fun countOne(kind: Kind) {
        val today = LocalDate.now()
        val n = used(kind, today) + 1
        Prefs.putCache("tb_${kind.key}_day", today.toString())
        Prefs.putCache("tb_${kind.key}_n", n.toString())
        _tick.value++
    }
''', r'''    /**
     * Takes one of today's requests before asking. Before, the count was only written after the
     * answer arrived, so two quick taps could both get past the limit. Returns false when none are
     * left; [refund] gives the request back when it fails.
     */
    @Synchronized
    private fun reserve(kind: Kind): Boolean {
        val today = LocalDate.now()
        val n = used(kind, today)
        if (n >= DAILY_LIMIT) return false
        Prefs.putCache("tb_${kind.key}_day", today.toString())
        Prefs.putCache("tb_${kind.key}_n", (n + 1).toString())
        _tick.value++
        return true
    }

    @Synchronized
    private fun refund(kind: Kind) {
        val n = used(kind)
        if (n <= 0) return
        Prefs.putCache("tb_${kind.key}_n", (n - 1).toString())
        _tick.value++
    }
''', "TB reserve")
    t = sub(t, r'''        if (left(Kind.FACT) <= 0) throw BitException("You've used today's $DAILY_LIMIT facts. More tomorrow, or reset in Settings \u2192 Zmanim.")
        val o = ask(s, factSystem(), factUser(date, rolledEvening), "fact")
        val fact = o.optString("fact").trim()
        if (fact.isBlank()) throw BitException("The answer was empty. Try again.")''',
            r'''        if (!reserve(Kind.FACT)) throw BitException("You've used today's $DAILY_LIMIT facts. More tomorrow, or reset in Settings \u2192 Zmanim.")
        val o = try { ask(s, factSystem(), factUser(date, rolledEvening), "fact") } catch (e: Throwable) { refund(Kind.FACT); throw e }
        val fact = o.optString("fact").trim()
        if (fact.isBlank()) { refund(Kind.FACT); throw BitException("The answer was empty. Try again.") }''', "TB fact")
    t = sub(t, "        save(factKey(date), bit)\n        countOne(Kind.FACT)\n", "        save(factKey(date), bit)\n", "TB fact count")
    t = sub(t, r'''        if (left(Kind.VORT) <= 0) throw BitException("You've used today's $DAILY_LIMIT vorts. Reset in Settings \u2192 Zmanim for more.")
        val o = ask(s, vortSystem(), vortUser(date), "vort")
        val q = o.optString("question").trim()
        val a = o.optString("answer").trim()
        if (q.isBlank() && a.isBlank()) throw BitException("The answer was empty. Try again.")''',
            r'''        if (!reserve(Kind.VORT)) throw BitException("You've used today's $DAILY_LIMIT vorts. Reset in Settings \u2192 Zmanim for more.")
        val o = try { ask(s, vortSystem(), vortUser(date), "vort") } catch (e: Throwable) { refund(Kind.VORT); throw e }
        val q = o.optString("question").trim()
        val a = o.optString("answer").trim()
        if (q.isBlank() && a.isBlank()) { refund(Kind.VORT); throw BitException("The answer was empty. Try again.") }''', "TB vort")
    t = sub(t, "        save(vortKey(date), bit)\n        countOne(Kind.VORT)\n", "        save(vortKey(date), bit)\n", "TB vort count")
    t = splice(t, "    private suspend fun ask(s: AppSettings, system: String, user: String, what: String): JSONObject {",
               "    private fun friendly(e: Throwable, s: AppSettings): String {", r'''    /** Asks the main AI service, then each backup key in order, until one answers. */
    private suspend fun ask(s: AppSettings, system: String, user: String, what: String): JSONObject {
        val routes = AiKeys.routes(s)
        if (routes.isEmpty()) throw BitException("Set up an AI key first: Settings \u2192 AI & API keys.")
        var lastMsg = ""
        for ((i, r) in routes.withIndex()) {
            val isLast = i == routes.lastIndex
            val resting = AiKeys.restingFor(r)
            if (resting != null && !isLast) {
                EventLog.log("Torah", "Skipping ${r.name} ($resting)")
                continue
            }
            val rs = r.applyTo(s)
            EventLog.log("Torah", "Asking $r for a $what")
            var attempt = 1
            while (true) {
                try {
                    val text = callOnce(rs, r.key, r.modelOrDefault, system, user)
                    val o = InviteScanner.extractJson(text)
                        ?: throw BitException("The answer couldn't be read. Try again.")
                    AiKeys.markOk(r)
                    EventLog.log("Torah", "Got a $what from ${r.name}: \u201C${o.optString("title").take(60)}\u201D")
                    return o
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // With backups left, move on at once; only the last key gets a second try.
                    if (isLast && attempt < 2 && e is HttpException && (e.code == 429 || e.code >= 500)) {
                        attempt++
                        delay(4_000)
                        continue
                    }
                    AiKeys.markFailed(r, e)
                    lastMsg = AiKeys.scrub(friendly(e, rs), s)
                    EventLog.log("Torah", "${r.name} failed: $lastMsg")
                    break
                }
            }
        }
        throw BitException(if (routes.size > 1) "No AI service answered. Last error: $lastMsg" else lastMsg)
    }

''', "TB ask")
    t = sub(t, r'''Check it in Settings \u2192 Calendar & events \u2192 Invitation scanner."''',
            r'''Check it in Settings \u2192 AI & API keys."''', "TB 401 text")
    t = sub(t, r'''doesn't know the model set in the invitation scanner (404). Pick one from the list."''',
            r'''doesn't know the model set in Settings \u2192 AI & API keys (404). Pick one from the list."''', "TB 404 text")
    results[p] = t

# ======================================================================== InviteScan.kt (UI)
p = BASE / "ui/InviteScan.kt"
t = p.read_text(encoding="utf-8")
if "InviteScannerOptions" not in t:
    t = sub(t, "import app.camdeck.data.AppSettings\n",
            "import app.camdeck.data.AiKeys\nimport app.camdeck.data.AiUsage\nimport app.camdeck.data.AppSettings\n", "UI imports")
    t = sub(t, r'''    val hasKey = settings.visionKey.isNotBlank()
    var stage by remember { mutableStateOf<ScanStage>(if (startWithCamera && hasKey) ScanStage.Camera else ScanStage.Pick) }
''', r'''    // Main key or any backup. Before, a scan was only possible with a main key.
    val hasKey = AiKeys.hasAny(settings)
    // Checked when the dialog opens; the scan checks again before anything is sent.
    val limitMsg = remember { AiUsage.blockedReason() }
    var stage by remember { mutableStateOf<ScanStage>(if (startWithCamera && hasKey && limitMsg == null) ScanStage.Camera else ScanStage.Pick) }
''', "UI hasKey")
    t = sub(t, r'''                    if (!hasKey) {
                        Text(
                            "Add an API key first: Settings \u2192 Calendar & events \u2192 Invitation scanner.",
                            color = Palette.Warn, fontSize = 15.sp
                        )
                    } else {''', r'''                    if (!hasKey) {
                        Text(
                            "Add an API key first: Settings \u2192 AI & API keys.",
                            color = Palette.Warn, fontSize = 15.sp
                        )
                    } else if (limitMsg != null) {
                        Text(limitMsg, color = Palette.Warn, fontSize = 15.sp)
                    } else {''', "UI pick text")
    t = sub(t, "Button(enabled = hasKey, onClick = { openCamera() })",
            "Button(enabled = hasKey && limitMsg == null, onClick = { openCamera() })", "UI camera btn")
    t = sub(t, "OutlinedButton(enabled = hasKey, onClick = {",
            "OutlinedButton(enabled = hasKey && limitMsg == null, onClick = {", "UI pick btn")
    t = sub(t, "/** Settings -> Calendar & events: which vision service reads invitations, and its key. */",
            "/** Settings -> AI & API keys: the main AI service, its model and its key. */", "UI doc")
    t = sub(t, r'''    SectionHeader("Invitation scanner", "Photograph a wedding, bar mitzvah or any invitation; CamDeck fills in the event and you check it before saving.")''',
            r'''    SectionHeader("Main AI service", "Used first for invitation scans, the fact of the day and the Friday vort. If it fails, the backup keys below are tried in order.")''',
            "UI header")
    t = sub(t, "    var scanning by remember { mutableStateOf(false) }\n    var loading by remember { mutableStateOf(false) }\n",
            "    var loading by remember { mutableStateOf(false) }\n", "UI unused scanning")
    t = tail(t, '''        ThinDivider()
        SwitchRow(
            "Titles: last name first",''', r'''        Hint("The key is never shown again, never written to the log, and left out of backups and settings exports.")
    }
}

/** Settings -> Calendar & events: invitation scanner options and a button to scan one. */
@Composable
fun InviteScannerOptions(s: AppSettings) {
    var scanning by remember { mutableStateOf(false) }
    SectionHeader(
        "Invitation scanner",
        "Photograph a wedding, bar mitzvah or any invitation; CamDeck fills in the event and you check it before saving. The AI service, backup keys and scan limits are in Settings \u2192 AI & API keys."
    )
    SettingsCard {
        SwitchRow(
            "Titles: last name first",
            "\u05D7\u05EA\u05D5\u05E0\u05D4: \u05DB\u05D4\u05DF \u05DE\u05E9\u05D4 & \u05DC\u05D5\u05D9 \u05E9\u05E8\u05D4 / Wedding: Cohen Moshe & Levi Sarah. Off: the title as the scanner wrote it.",
            s.inviteLastFirst
        ) { v -> Prefs.update { it.copy(inviteLastFirst = v) } }
        SwitchRow("Camera icon on the month calendar", "One tap opens the camera to scan an invitation.", s.calScanIcon) { v ->
            Prefs.update { it.copy(calScanIcon = v) }
        }
        Hint(
            "Privacy: the photo goes only to the AI service that reads it (the main one, or a backup if the main one fails), once per scan. " +
                "The photo and the event stay in CamDeck's private storage on this tablet (plus the tablet-calendar backup of the event text). " +
                "Every scan step is written to Settings \u2192 Diagnostics."
        )
        Button(onClick = { scanning = true }, enabled = AiKeys.hasAny(s), modifier = Modifier.padding(top = 4.dp)) {
            Text("\uD83D\uDCF7  Scan an invitation")
        }
    }
    if (scanning) InviteScanDialog(null) { scanning = false }
}
''', "UI split options")
    results[p] = t

# ======================================================================== SettingsScreen.kt
p = BASE / "ui/SettingsScreen.kt"
t = p.read_text(encoding="utf-8")
if "AiSettingsSection" not in t:
    t = sub(t, "import app.camdeck.data.CustomEvent\n", "import app.camdeck.data.AiKeys\nimport app.camdeck.data.CustomEvent\n", "SS import")
    t = sub(t, r'''    CALENDAR("Calendar & events", "\uD83D\uDCC5"),
''', r'''    CALENDAR("Calendar & events", "\uD83D\uDCC5"),
    AI("AI & API keys", "\uD83E\uDD16"),
''', "SS enum")
    t = sub(t, "                    Section.CALENDAR -> CalendarSection(activity, settings)\n",
            "                    Section.CALENDAR -> CalendarSection(activity, settings)\n                    Section.AI -> AiSettingsSection(settings)\n",
            "SS when")
    t = sub(t, '''        if (s.visionKey.isBlank()) Hint("To fill in an event from a photo of an invitation, set up the Invitation scanner below.")''',
            r'''        if (!AiKeys.hasAny(s)) Hint("To fill in an event from a photo of an invitation, add an AI key in Settings \u2192 AI & API keys.")''',
            "SS hint")
    t = sub(t, "    InviteScannerSettings(s)\n", "    InviteScannerOptions(s)\n", "SS scanner options")
    results[p] = t

for path, text in results.items():
    path.write_text(text, encoding="utf-8")
    print(f"patched {path}")
print("done" if results else "nothing to patch")
