package app.camdeck.info

import app.camdeck.data.AiKeys
import app.camdeck.data.AppSettings
import app.camdeck.data.Prefs
import app.camdeck.data.VisionProvider
import app.camdeck.util.EventLog
import app.camdeck.util.HttpException
import app.camdeck.util.NetUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * Small AI features that use the same AI service and key as the invitation scanner
 * (Settings → Calendar & events → Invitation scanner), so there's nothing extra to set up:
 *
 *  - FACT: an interesting Jewish fact tied to a Hebrew date (something that happened on that date,
 *    a yahrzeit, the day's halachic meaning…). Limited to [DAILY_LIMIT] new requests a day.
 *  - VORT: on Fridays, a short vort on this week's parsha for the Shabbos table. Same limit,
 *    counted separately.
 *  - KIDS: a short, fun fact for children, always within a Torah outlook (see [kidsSystem]): Torah stories,
 *    mitzvos, Yamim Tovim, the Hebrew letters, or a wonder of Hashem's world. Its own limit, [KIDS_LIMIT].
 *    The button is optional (off by default, Settings → Zmanim).
 *
 * Limits reset at midnight, or with "Reset" in Settings → Zmanim. An answer is saved, so
 * opening the same date's fact (or this week's vort, or today's kids fact) again shows it without using
 * a request; only "Another one" asks again. Only successful answers count against the limit.
 *
 * Recent titles are remembered and sent with the next request, so the same one isn't repeated.
 */
object TorahBits {
    enum class Kind(val key: String) { FACT("fact"), VORT("vort"), KIDS("kids") }

    const val DAILY_LIMIT = 2
    const val KIDS_LIMIT = 5
    private const val TIMEOUT_MS = 90_000
    private const val KIDS_BUTTON_KEY = "tb_kids_button"

    fun limit(kind: Kind): Int = if (kind == Kind.KIDS) KIDS_LIMIT else DAILY_LIMIT

    data class Bit(
        val kind: Kind,
        val title: String,
        val body: String,          // the fact, or the vort's question + answer
        val extra: String = "",    // vort: the pasuk; fact: how it's tied to the date
        val takeaway: String = "", // vort: the takeaway; kids: a question to ask the children
        val source: String = "",
        val forLabel: String = "", // "27 Kislev 5787" or "Parshas Vayeshev"
    ) {
        fun toJson(): JSONObject = JSONObject().put("k", kind.name).put("t", title).put("b", body).put("e", extra)
            .put("w", takeaway).put("s", source).put("f", forLabel)

        companion object {
            fun fromJson(o: JSONObject): Bit? = try {
                Bit(
                    Kind.valueOf(o.getString("k")), o.optString("t"), o.optString("b"), o.optString("e"),
                    o.optString("w"), o.optString("s"), o.optString("f"),
                )
            } catch (_: Exception) { null }
        }
    }

    class BitException(message: String) : Exception(message)

    // ------------------------------------------------------------ kids button on / off

    private val _kidsButton = MutableStateFlow(false)
    @Volatile private var kidsLoaded = false

    /** Whether the kids' fact button shows on the clock. Kept on the tablet (off by default). */
    val kidsButton: StateFlow<Boolean>
        get() {
            if (!kidsLoaded && Prefs.ready) {
                kidsLoaded = true
                _kidsButton.value = Prefs.getCache(KIDS_BUTTON_KEY) == "1"
            }
            return _kidsButton
        }

    fun setKidsButton(on: Boolean) {
        Prefs.putCache(KIDS_BUTTON_KEY, if (on) "1" else "0")
        kidsLoaded = true
        _kidsButton.value = on
    }

    // ------------------------------------------------------------ daily limit

    private val _tick = MutableStateFlow(0)
    /** Changes whenever a count changes, so the UI can redraw "1 of 2 left". */
    val tick: StateFlow<Int> = _tick

    private fun used(kind: Kind, today: LocalDate = LocalDate.now()): Int {
        val day = Prefs.getCache("tb_${kind.key}_day")
        if (day != today.toString()) return 0
        return Prefs.getCache("tb_${kind.key}_n")?.toIntOrNull() ?: 0
    }

    fun left(kind: Kind): Int = (limit(kind) - used(kind)).coerceAtLeast(0)

    /**
     * Takes one of today's requests before asking. Before, the count was only written after the
     * answer arrived, so two quick taps could both get past the limit. Returns false when none are
     * left; [refund] gives the request back when it fails.
     */
    @Synchronized
    private fun reserve(kind: Kind): Boolean {
        val today = LocalDate.now()
        val n = used(kind, today)
        if (n >= limit(kind)) return false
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

    /** Settings → Zmanim → Reset: all counts back to zero for today. */
    fun resetLimits() {
        Kind.entries.forEach { Prefs.putCache("tb_${it.key}_n", "0") }
        _tick.value++
        EventLog.log("Torah", "Daily limits reset from Settings")
    }

    // ------------------------------------------------------------ saved answers

    fun factKey(date: LocalDate): String {
        val p = HebrewDate.partsOf(date)
        return "fact_${p.year}_${p.month}_${p.day}"
    }

    fun vortKey(date: LocalDate): String = "vort_" + fridayOf(date)

    fun kidsKey(date: LocalDate): String = "kids_$date"

    fun keyFor(kind: Kind, date: LocalDate): String = when (kind) {
        Kind.FACT -> factKey(date)
        Kind.VORT -> vortKey(date)
        Kind.KIDS -> kidsKey(date)
    }

    private fun fridayOf(d: LocalDate): LocalDate {
        var x = d
        while (x.dayOfWeek != DayOfWeek.FRIDAY) x = x.minusDays(1)
        return x
    }

    fun saved(key: String): Bit? = Prefs.getCache("tb_$key")?.let { raw ->
        try { Bit.fromJson(JSONObject(raw)) } catch (_: Exception) { null }
    }

    private fun save(key: String, bit: Bit) {
        Prefs.putCache("tb_$key", bit.toJson().toString())
        val kind = bit.kind.key
        val seen = recentTitles(bit.kind).toMutableList()
        seen.add(0, bit.title)
        Prefs.putCache("tb_seen_$kind", JSONArray(seen.distinct().take(40)).toString())
    }

    private fun recentTitles(kind: Kind): List<String> = try {
        val a = JSONArray(Prefs.getCache("tb_seen_${kind.key}") ?: "[]")
        (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    // ------------------------------------------------------------ calendar context

    private fun hebrewLabel(date: LocalDate): Pair<String, String> {
        val p = HebrewDate.partsOf(date)
        return "${p.day} ${p.monthName} ${p.year}" to "${HebrewDate.letters(p.day)} ${p.monthHe} ${HebrewDate.letters(p.year)}"
    }

    private fun itemsAround(date: LocalDate): List<HolidayItem> {
        val all = HebcalMonth.data.value
        val ym = YearMonth.from(date)
        return all[ym.minusMonths(1).toString()].orEmpty() + all[ym.toString()].orEmpty() + all[ym.plusMonths(1).toString()].orEmpty()
    }

    /** This week's parsha (read on the coming Shabbos), e.g. "Vayeshev" / "וישב", or null if not loaded. */
    fun parshaFor(date: LocalDate): Pair<String, String>? {
        val p = itemsAround(date).firstOrNull { it.category == "parashat" && !it.date.isBefore(date) && it.date.isBefore(date.plusDays(7)) }
            ?: return null
        return p.title.removePrefix("Parashat ").trim() to p.hebrew
    }

    // ------------------------------------------------------------ prompts

    private fun factSystem(): String = """
You are a learned, warm Jewish educator with deep knowledge of Tanach, Talmud, Midrash, halacha, minhag and Jewish history. You write one short, genuinely interesting fact connected to a specific Hebrew date, for a family display in a frum home.

How to choose the fact, in this order of preference:
1. Something that happened on this exact Hebrew date according to Tanach, Chazal, or reliable Jewish history (for example: the Mabul began 17 Cheshvan; Moshe's birth and passing on 7 Adar; the Chashmona'im's victory on 25 Kislev; the Alter Rebbe's release on 19 Kislev).
2. The yahrzeit (or birthday) of a well-known Tanna, Amora, Rishon, Acharon, Rebbe or Gadol that falls on this date, with one striking story or teaching from him that people usually don't know.
3. The halachic or minhag significance of this date (Rosh Chodesh, a fast, Yom Tov, Chol HaMoed, a day without Tachanun, an Issru Chag, a day mentioned in Megillas Ta'anis, a zman in the year such as the start of saying V'sein Tal U'matar).
4. Only if nothing well documented is tied to this date: a fascinating fact about this Hebrew month or about this week's parsha, and say plainly that it's about the month or parsha.

Accuracy rules (most important):
- Only state things that are well documented. Never invent an event, a date, a quote, a story or a source.
- If sources disagree about the date, say so briefly ("according to the Seder Hadoros…", "some say…").
- Give a real source a reader could look up (e.g. "Rosh Hashanah 11a", "Rashi on Bereishis 7:11", "Seder Hadoros", "Kitzur Shulchan Aruch 21:1", "HaYom Yom, 19 Kislev"). If you are not sure of an exact citation, name the work only.

What makes it interesting:
- Lead with the surprising part. A little-known detail, a story, a number, a connection between two things, or why it still matters today.
- No generic filler ("This is a special day…"), no sermonizing, no emojis.
- 80 to 150 words of plain English. Use common Ashkenazi transliteration (Shabbos, Bais HaMikdash) and Hebrew words where natural.

Reply with ONLY one JSON object, no markdown:
{"title": "a short, intriguing headline (max 9 words)", "fact": "the text", "tie": "how it is tied to the date: 'happened on this date' | 'yahrzeit' | 'birthday' | 'this day in halacha' | 'about this month' | 'about this week's parsha'", "source": "where to look it up"}
""".trimIndent()

    private fun factUser(date: LocalDate, rolledEvening: Boolean): String {
        val (en, he) = hebrewLabel(date)
        val items = itemsAround(date).filter { it.date == date && it.category in setOf("holiday", "roshchodesh", "omer") }
            .joinToString("; ") { it.title }
        val parsha = parshaFor(date)?.first
        val seen = recentTitles(Kind.FACT).take(25)
        return buildString {
            append("Hebrew date: $en ($he).")
            append(" It begins at nightfall on ${date.minusDays(1)} and continues through the daytime of $date (${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)}).")
            if (rolledEvening) append(" It is now the evening, so this date has just begun.")
            if (items.isNotBlank()) append(" On the calendar today: $items.")
            if (parsha != null) append(" This week's parsha: $parsha.")
            if (seen.isNotEmpty()) append(" Do NOT repeat any of these facts already shown: " + seen.joinToString(" | ") + ".")
            append(" Write the fact for this Hebrew date.")
        }
    }

    private fun vortSystem(): String = """
You are a gifted Torah teacher writing ONE short vort (dvar Torah) on this week's parsha, for a father to say at the Friday-night Shabbos table. It must make people at the table stop and think "I never noticed that!"

Structure:
1. Pick ONE specific pasuk from the parsha. Avoid the 3 or 4 most over-told vorts on this parsha; choose a less obvious pasuk or a fresh angle.
2. Ask a sharp question a thoughtful listener would notice in the words themselves: an extra or missing word, an unusual order, a change of name or tense, a repetition, or something that seems to contradict another pasuk or Rashi.
3. Answer it with an insight from a classic source: Rashi, Ramban, Ibn Ezra, Sforno, Ohr HaChaim, Kli Yakar, Kedushas Levi, Sfas Emes, Chasam Sofer, Beis HaLevi, Meshech Chochma, Netziv, Likkutei Sichos of the Lubavitcher Rebbe, Darash Moshe, Rav Shimshon Raphael Hirsch, and the like. The answer should click: it explains the question, not just "a lesson."
4. End with one short, practical takeaway for this week, said simply.

Rules:
- Accuracy first: only attribute an idea to a specific sefer or person if you are confident it is really his. If you are not sure, say "a thought" or "it's been suggested" instead of inventing an attribution. Never invent a quote.
- Quote the pasuk correctly in Hebrew with its reference (e.g. Bereishis 37:2), plus a short English translation.
- 150 to 230 words for question + answer + takeaway together, so it can be said out loud in about two minutes.
- Warm, clear, spoken English; Ashkenazi transliteration (Shabbos, Yaakov); no preaching, no emojis, no "In this week's parsha we learn…" opening.

Reply with ONLY one JSON object, no markdown:
{"title": "a catchy title (max 8 words)", "pasuk_ref": "book chapter:verse", "pasuk": "Hebrew text — English translation", "question": "...", "answer": "...", "takeaway": "...", "source": "who the idea is from, or 'a thought'"}
""".trimIndent()

    private fun vortUser(date: LocalDate): String {
        val parsha = parshaFor(date)
        val shabbos = date.plusDays(((DayOfWeek.SATURDAY.value - date.dayOfWeek.value + 7) % 7).toLong())
        val (en, he) = hebrewLabel(shabbos)
        val seen = recentTitles(Kind.VORT).take(25)
        return buildString {
            if (parsha != null) append("This week's parsha: Parshas ${parsha.first}${if (parsha.second.isNotBlank()) " (${parsha.second})" else ""}.")
            else append("This week's parsha is the one read on Shabbos $shabbos ($en / $he); work out which parsha that is (outside Eretz Yisrael).")
            append(" Shabbos is $en ($he).")
            if (seen.isNotEmpty()) append(" Do NOT repeat any of these vorts already given: " + seen.joinToString(" | ") + ".")
            append(" Write the vort.")
        }
    }

    /**
     * The kids' fact. Written for a frum home: everything is seen through a Torah outlook, and topics that could
     * clash with it (or that a parent wouldn't want on the dashboard) are excluded outright rather than "handled".
     */
    private fun kidsSystem(): String = """
You are a warm, fun rebbe/morah writing ONE short "Did you know?" fact for children aged about 5 to 12 in a frum (Orthodox Jewish) home. It shows on the family's kitchen display, and parents read it with their children.

What to write about (pick one, vary between them):
- A detail from a story in Chumash, Navi or Midrash that children love (told as Chazal tell it).
- A mitzvah, bracha or minhag and something interesting about it (e.g. why we say a certain bracha, how a mezuzah is written).
- This week's parsha, or the coming Yom Tov / Rosh Chodesh / fast, explained simply.
- The Aleph-Beis, a Hebrew word and what's hidden in it, or a number in the Torah.
- A wonder of Hashem's world (animals, the body, the sky, plants, weather), told as "look how amazing Hashem made...". You may mention the bracha one says on it.

It MUST fit an Orthodox Jewish outlook. Never include, hint at or argue about:
- evolution, "millions/billions of years", the age of the world or the universe, cavemen, or anything dated earlier than Creation; for nature facts, describe what something does now, not where it "came from";
- other religions, their holidays or figures; Christmas, Halloween, Valentine's, etc.;
- TV, movies, video games, celebrities, sports stars or pop culture;
- anything scary, violent, sad or gross (no death, accidents, wars, illness, monsters), romance, or anything immodest;
- non-kosher food as something tempting; anything that makes light of a mitzvah, a Tzaddik or Hashem.
If you are not sure a topic fits, choose a different one.

Accuracy: only state things that are true and well known. For Torah content give the source (e.g. "Rashi on Bereishis 1:16", "Midrash Rabbah"); never invent a Midrash, a quote or a source. For a nature fact, only well-established facts.

Style: 2 to 4 short sentences, simple words a 7-year-old understands, cheerful and full of wonder, no emojis. Ashkenazi transliteration (Shabbos, Moshe Rabbeinu, Hashem). End with one easy question the parent can ask the children.

Reply with ONLY one JSON object, no markdown:
{"title": "a fun headline (max 7 words)", "fact": "the text", "ask": "a question to ask the children", "source": "where it's from, or 'nature'"}
""".trimIndent()

    private fun kidsUser(date: LocalDate): String {
        val (en, he) = hebrewLabel(date)
        val items = itemsAround(date).filter { !it.date.isBefore(date) && it.date.isBefore(date.plusDays(8)) &&
            it.category in setOf("holiday", "roshchodesh") }.joinToString("; ") { it.title }
        val parsha = parshaFor(date)?.first
        val seen = recentTitles(Kind.KIDS).take(30)
        return buildString {
            append("Today is $en ($he), a ${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)}.")
            if (parsha != null) append(" This week's parsha: $parsha.")
            if (items.isNotBlank()) append(" Coming up this week: $items.")
            if (seen.isNotEmpty()) append(" Do NOT repeat any of these already shown: " + seen.joinToString(" | ") + ".")
            append(" Write one kids' fact.")
        }
    }

    // ------------------------------------------------------------ entry points

    /** A new fact for [date]; counts against today's limit only when it succeeds. */
    suspend fun newFact(s: AppSettings, date: LocalDate, rolledEvening: Boolean): Bit {
        if (!reserve(Kind.FACT)) throw BitException("You've used today's $DAILY_LIMIT facts. More tomorrow, or reset in Settings \u2192 Zmanim.")
        val o = try { ask(s, factSystem(), factUser(date, rolledEvening), "fact") } catch (e: Throwable) { refund(Kind.FACT); throw e }
        val fact = o.optString("fact").trim()
        if (fact.isBlank()) { refund(Kind.FACT); throw BitException("The answer was empty. Try again.") }
        val bit = Bit(
            Kind.FACT, o.optString("title").trim().ifBlank { "Did you know?" }, fact,
            extra = o.optString("tie").trim(), source = o.optString("source").trim(), forLabel = hebrewLabel(date).first,
        )
        save(factKey(date), bit)
        return bit
    }

    /** A new vort on this week's parsha; counts against today's vort limit only when it succeeds. */
    suspend fun newVort(s: AppSettings, date: LocalDate = LocalDate.now()): Bit {
        if (!reserve(Kind.VORT)) throw BitException("You've used today's $DAILY_LIMIT vorts. Reset in Settings \u2192 Zmanim for more.")
        val o = try { ask(s, vortSystem(), vortUser(date), "vort") } catch (e: Throwable) { refund(Kind.VORT); throw e }
        val q = o.optString("question").trim()
        val a = o.optString("answer").trim()
        if (q.isBlank() && a.isBlank()) { refund(Kind.VORT); throw BitException("The answer was empty. Try again.") }
        val parsha = parshaFor(date)
        val pasuk = listOf(o.optString("pasuk").trim(), o.optString("pasuk_ref").trim()).filter { it.isNotBlank() }.joinToString("  \u00B7  ")
        val bit = Bit(
            Kind.VORT, o.optString("title").trim().ifBlank { "A vort for the Shabbos table" },
            body = listOf(q, a).filter { it.isNotBlank() }.joinToString("\n\n"),
            extra = pasuk, takeaway = o.optString("takeaway").trim(), source = o.optString("source").trim(),
            forLabel = if (parsha != null) "Parshas ${parsha.first}" else "This week's parsha",
        )
        save(vortKey(date), bit)
        return bit
    }

    /** A new kids' fact for [date]; counts against today's kids limit only when it succeeds. */
    suspend fun newKids(s: AppSettings, date: LocalDate = LocalDate.now()): Bit {
        if (!reserve(Kind.KIDS)) throw BitException("That's today's $KIDS_LIMIT kids' facts. More tomorrow!")
        val o = try { ask(s, kidsSystem(), kidsUser(date), "kids' fact") } catch (e: Throwable) { refund(Kind.KIDS); throw e }
        val fact = o.optString("fact").trim()
        if (fact.isBlank()) { refund(Kind.KIDS); throw BitException("The answer was empty. Try again.") }
        val bit = Bit(
            Kind.KIDS, o.optString("title").trim().ifBlank { "Did you know?" }, fact,
            takeaway = o.optString("ask").trim(), source = o.optString("source").trim(), forLabel = "For the children",
        )
        save(kidsKey(date), bit)
        return bit
    }

    // ------------------------------------------------------------ AI call (text only)

    private const val SCHEME = "https://"
    private val OPENAI_HOST = listOf("api", "openai", "com").joinToString(".")
    private val GEMINI_HOST = listOf("generativelanguage", "googleapis", "com").joinToString(".")
    private val ANTHROPIC_HOST = listOf("api", "anthropic", "com").joinToString(".")
    private val OPENROUTER_HOST = listOf("openrouter", "ai").joinToString(".")

    /** Asks the main AI service, then each backup key in order, until one answers. */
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

    private fun friendly(e: Throwable, s: AppSettings): String {
        val p = s.visionProvider.label
        return when (e) {
            is BitException -> e.message ?: "Something went wrong."
            is HttpException -> when (e.code) {
                401, 403 -> "$p refused the API key (${e.code}). Check it in Settings \u2192 AI & API keys."
                402 -> "$p says the account has no credits (402). Pick a free model or add credits."
                404 -> "$p doesn't know the model set in Settings \u2192 AI & API keys (404). Pick one from the list."
                429 -> "$p is busy or the quota is used up (429). Try again in a minute."
                in 500..599 -> "$p had a server problem (${e.code}). Try again later."
                else -> "$p answered with an error (${e.code}): ${e.reason}"
            }
            is SocketTimeoutException -> "$p didn't answer in time. Try again, or pick a faster model."
            is UnknownHostException -> "No internet, or a filter is blocking $p."
            else -> "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
        }
    }

    private suspend fun callOnce(s: AppSettings, key: String, model: String, system: String, user: String): String =
        when (s.visionProvider) {
            VisionProvider.OPENAI -> {
                val body = JSONObject().put("model", model)
                    .put("response_format", JSONObject().put("type", "json_object"))
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", system))
                        .put(JSONObject().put("role", "user").put("content", user)))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + OPENAI_HOST + "/v1/chat/completions", body.toString(),
                    mapOf("Authorization" to "Bearer " + key), TIMEOUT_MS))
                res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            }
            VisionProvider.GEMINI -> {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", user)))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.9))
                val url = SCHEME + GEMINI_HOST + "/v1beta/models/" + model + ":generateContent"
                val res = JSONObject(NetUtil.httpPostJson(url, body.toString(), mapOf("x-goog-api-key" to key), TIMEOUT_MS))
                val parts = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw BitException("Gemini returned no answer.")
                (0 until parts.length()).map { parts.getJSONObject(it) }
                    .filter { !it.optBoolean("thought", false) }.joinToString("") { it.optString("text") }
            }
            VisionProvider.OPENROUTER -> {
                val body = JSONObject().put("model", model).put("max_tokens", 1500).put("temperature", 0.9)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", system))
                        .put(JSONObject().put("role", "user").put("content", user)))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + OPENROUTER_HOST + "/api/v1/chat/completions", body.toString(),
                    mapOf("Authorization" to "Bearer " + key, "X-Title" to "CamDeck"), TIMEOUT_MS))
                res.optJSONObject("error")?.let { err ->
                    throw HttpException(err.optInt("code", 502), err.optString("message"), err.toString().take(600))
                }
                res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                    .ifBlank { throw BitException("OpenRouter returned an empty answer.") }
            }
            VisionProvider.ANTHROPIC -> {
                val body = JSONObject().put("model", model).put("max_tokens", 1500).put("system", system)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
                val res = JSONObject(NetUtil.httpPostJson(SCHEME + ANTHROPIC_HOST + "/v1/messages", body.toString(),
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), TIMEOUT_MS))
                val content = res.getJSONArray("content")
                (0 until content.length()).map { content.getJSONObject(it) }
                    .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
            }
        }
}
