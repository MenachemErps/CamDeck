package app.camdeck.info

import android.content.Context
import app.camdeck.data.AppSettings
import app.camdeck.data.ZSource
import app.camdeck.util.EventLog
import app.camdeck.util.NetUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

/**
 * Daily zmanim from two free sources, no account or key needed:
 *
 *  - Chabad.org: the same web service the Chabad.org zmanim page itself calls. It is not an
 *    official, documented public API, so it can change without notice. Needs a US ZIP code or a
 *    Chabad.org city ID.
 *  - Hebcal: an official, documented free API (CC BY 4.0). Works from latitude/longitude, so it
 *    uses the weather location. Used automatically when Chabad.org fails or isn't set up.
 *
 * Both are mapped onto the same keys ("shkiah", "shma", ...) so the user's choice of which zmanim
 * to show keeps working whichever source answers.
 *
 * Preloading: after today's times load, the next [AHEAD] days are downloaded too (8 days in
 * total) and kept on the tablet. That gives:
 *  - the coming candle lighting and Shabbos / Yom Tov end all week, straight from the same source
 *    as the other zmanim ("candles" / "shabbosEnds" are no longer Friday/Saturday-only);
 *  - a zmanim list for any of those days in the big calendar without waiting;
 *  - today's times even if the internet is down at midnight (yesterday's preload covers it).
 * Days already preloaded within the last [FRESH_MS] are not downloaded again, so the regular
 * refresh loop costs nothing extra. The preload is thrown away when the location or source changes.
 *
 * Host names are built from parts: the upload path replaces literal web addresses.
 *
 * Concurrency: one Mutex serialises every download (dashboard loop, Settings "Load now", preload,
 * calendar look-ups), so two downloads never race and older data never overwrites newer data.
 */
object DailyZmanim {

    data class Entry(val key: String, val en: String, val he: String, val time: LocalDateTime)

    data class Day(
        val date: LocalDate,
        val place: String,
        val entries: List<Entry>,
        val source: String,
        val fetchedAt: Long,
    )

    /**
     * [day] is today's data as shown on the dashboard. [days] holds preloaded / looked-up days by
     * date (today included once it has loaded).
     */
    data class State(
        val day: Day? = null,
        val loading: Boolean = false,
        val error: String = "",
        val days: Map<LocalDate, Day> = emptyMap(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val mutex = Mutex()
    private const val CACHE = "daily_zmanim_cache"

    /** Days after today to preload. 7 → today plus the next 7 = 8 days. */
    const val AHEAD = 7
    private const val FRESH_MS = 20L * 60 * 60 * 1000

    /** Location/source the preloaded days belong to; a change empties the preload. */
    @Volatile private var cacheLoc: String = ""

    /** Canonical keys, in day order, with English and Hebrew names. */
    val NAMES: LinkedHashMap<String, Pair<String, String>> = linkedMapOf(
        "alos" to ("Alos Hashachar" to "עלות השחר"),
        "misheyakir" to ("Earliest Tallis" to "זמן ציצית ותפילין"),
        "netz" to ("Netz (sunrise)" to "הנץ החמה"),
        "shmaMGA" to ("Latest Shema (MGA)" to "סוף זמן ק\"ש מג\"א"),
        "shma" to ("Latest Shema" to "סוף זמן ק\"ש"),
        "tefilaMGA" to ("Latest Shacharis (MGA)" to "סוף זמן תפילה מג\"א"),
        "tefila" to ("Latest Shacharis" to "סוף זמן תפילה"),
        "chatzos" to ("Chatzos" to "חצות היום"),
        "minchaGedola" to ("Mincha Gedola" to "מנחה גדולה"),
        "minchaKetana" to ("Mincha Ketana" to "מנחה קטנה"),
        "plag" to ("Plag Hamincha" to "פלג המנחה"),
        "candles" to ("Candle lighting" to "הדלקת נרות"),
        "shkiah" to ("Shkiah" to "שקיעה"),
        "tzeis" to ("Tzeis Hakochavim" to "צאת הכוכבים"),
        "shabbosEnds" to ("Shabbos/Yom Tov ends" to "מוצאי שבת/יו\"ט"),
        "chatzosNight" to ("Chatzos (night)" to "חצות הלילה"),
    )

    /** One line under each zman in Settings, so it's clear how similar ones differ. */
    val DESCRIPTIONS: Map<String, String> = mapOf(
        "alos" to "Dawn",
        "misheyakir" to "Earliest time for tallis and tefillin",
        "netz" to "Sunrise",
        "shmaMGA" to "Magen Avraham: the earlier, stricter time",
        "shma" to "Gra / Baal HaTanya: the standard time",
        "tefilaMGA" to "Magen Avraham: the earlier, stricter time",
        "tefila" to "Gra / Baal HaTanya: the standard time",
        "chatzos" to "Midday",
        "minchaGedola" to "Earliest Mincha",
        "minchaKetana" to "",
        "plag" to "",
        "candles" to "The coming Friday / Erev Yom Tov, shown all week with its day",
        "shkiah" to "Sunset",
        "tzeis" to "Nightfall",
        "shabbosEnds" to "When the coming Shabbos / Yom Tov ends, shown all week with its day",
        "chatzosNight" to "Midnight",
    )

    /**
     * Keys that show the *coming* time all week (from the preloaded days, or Hebcal's calendar when
     * the zmanim source doesn't give them) instead of only on the day itself.
     */
    val WEEKLY_KEYS = setOf("candles", "shabbosEnds")

    /** Old keys from earlier versions, and what they are called now. */
    val LEGACY_KEYS = mapOf("nextCandles" to "candles", "nextHavdalah" to "shabbosEnds")

    fun canonicalKey(key: String): String = LEGACY_KEYS[key] ?: key

    private val CHABAD_KEYS = mapOf(
        "AlosHashachar" to "alos", "EarliestTefillin" to "misheyakir", "NetzHachamah" to "netz",
        "LatestShema" to "shma", "LatestTefillah" to "tefila", "Chatzos" to "chatzos",
        "MinchahGedolah" to "minchaGedola", "MinchahKetanah" to "minchaKetana", "PlagHaminchah" to "plag",
        "CandleLighting" to "candles", "Shkiah" to "shkiah", "Tzeis" to "tzeis",
        "ShabbosEnds" to "shabbosEnds", "ChatzosNight" to "chatzosNight",
    )

    private val HEBCAL_KEYS = mapOf(
        "alotHaShachar" to "alos", "misheyakir" to "misheyakir", "sunrise" to "netz",
        "sofZmanShmaMGA" to "shmaMGA", "sofZmanShma" to "shma", "sofZmanTfillaMGA" to "tefilaMGA",
        "sofZmanTfilla" to "tefila", "chatzot" to "chatzos", "minchaGedola" to "minchaGedola",
        "minchaKetana" to "minchaKetana", "plagHaMincha" to "plag", "sunset" to "shkiah",
        "tzeit85deg" to "tzeis", "chatzotNight" to "chatzosNight",
    )

    fun label(key: String, hebrew: Boolean, entry: Entry? = null): String {
        val n = NAMES[canonicalKey(key)]
        return when {
            n != null -> if (hebrew) n.second else n.first
            entry != null -> if (hebrew) entry.he.ifBlank { entry.en } else entry.en
            else -> key
        }
    }

    /**
     * The day to show as "today": the preloaded copy of [date] when there is one, otherwise the
     * last loaded day (which the views then mark as not updated). Before, the screen kept showing
     * yesterday's times after midnight whenever the internet was down, even though today's were
     * already saved on the tablet by the preload.
     */
    fun current(st: State = _state.value, date: LocalDate = LocalDate.now()): Day? =
        st.days[date] ?: st.day?.takeIf { it.date == date } ?: st.day

    /** A day that is already on the tablet (preloaded, looked up, or today's), or null. */
    fun cached(date: LocalDate): Day? {
        val st = _state.value
        return st.days[date] ?: st.day?.takeIf { it.date == date }
    }

    /**
     * The coming time for one of [WEEKLY_KEYS] from the preloaded days: today's if there is one
     * (even after it passed, so it stays on screen, dimmed, for the rest of the day), otherwise the
     * first one still ahead. Null when the source didn't give it (Hebcal's zmanim don't include
     * candle lighting); the views then fall back to Hebcal's calendar.
     */
    fun upcoming(key: String, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        val st = _state.value
        val today = now.toLocalDate()
        val all = (st.days.values + listOfNotNull(st.day))
            .filter { !it.date.isBefore(today) }
            .flatMap { d -> d.entries.filter { it.key == key }.map { it.time } }
            .distinct()
            .sorted()
        return all.firstOrNull { it.toLocalDate() == today } ?: all.firstOrNull { it.isAfter(now) }
    }

    fun loadCache(context: Context) {
        if (_state.value.day != null) return
        try {
            val sp = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
            val day = sp.getString("day", null)?.let { dayFromJson(JSONObject(it)) }
            val days = LinkedHashMap<LocalDate, Day>()
            sp.getString("days", null)?.let { raw ->
                val a = JSONArray(raw)
                for (i in 0 until a.length()) {
                    try {
                        val d = dayFromJson(a.getJSONObject(i))
                        days[d.date] = d
                    } catch (_: Exception) {
                    }
                }
            }
            cacheLoc = sp.getString("loc", "") ?: ""
            // If the saved "today" is old but the preload has the real today, show that instead.
            val today = LocalDate.now()
            val best = if (day?.date != today) days[today] ?: day else day
            _state.value = _state.value.copy(day = best, days = days)
        } catch (_: Exception) {
        }
    }

    /** True when Chabad.org has a location to ask for. */
    fun chabadReady(s: AppSettings) = s.zZip.isNotBlank() || s.zCityId.isNotBlank()

    private fun locKey(s: AppSettings) = listOf(s.zSource.name, s.zZip, s.zCityId, s.weatherLat, s.weatherLon).joinToString("|")

    /**
     * Downloads [date] (today), then preloads the following days. Tries the chosen source, falls
     * back to the other one. On total failure it uses the preloaded copy of the day if there is
     * one, otherwise keeps the previous day on screen (the views mark it as not updated).
     */
    suspend fun refresh(context: Context, s: AppSettings, date: LocalDate = LocalDate.now()): Boolean {
        val ok = mutex.withLock {
            try {
                refreshToday(context, s, date)
            } catch (e: CancellationException) {
                // Stopped part-way (settings changed, screen left): don't leave the card showing "loading" for good.
                _state.value = _state.value.copy(loading = false)
                throw e
            }
        }
        if (ok) {
            try {
                preloadAhead(context, s, date)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EventLog.log("Zmanim", "Preload stopped: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return ok
    }

    private suspend fun refreshToday(context: Context, s: AppSettings, date: LocalDate): Boolean {
        _state.value = _state.value.copy(loading = true)
        val key = locKey(s)
        if (key != cacheLoc) {
            // New location or source: the preloaded days are for somewhere else.
            cacheLoc = key
            _state.value = _state.value.copy(days = emptyMap())
        }
        val (d, errors) = fetchAny(s, date)
        if (d == null) {
            val msg = errors.joinToString("; ")
            EventLog.log("Zmanim", "Refresh failed: $msg")
            val pre = _state.value.days[date]
            if (pre != null) {
                EventLog.log("Zmanim", "Using the preloaded times for $date")
                _state.value = _state.value.copy(day = pre, loading = false, error = msg)
            } else {
                _state.value = _state.value.copy(loading = false, error = msg)
            }
            return false
        }
        val note = if (errors.isNotEmpty()) "${d.source} (${errors.first()})" else d.source
        val final = d.copy(source = note)
        _state.value = _state.value.copy(day = final, loading = false, error = "", days = _state.value.days + (date to final))
        save(context)
        return true
    }

    /**
     * Downloads the [AHEAD] days after [from] that aren't already on the tablet and fresh. Stops at
     * the first failure (usually: offline) and tries again on the next refresh.
     */
    suspend fun preloadAhead(context: Context, s: AppSettings, from: LocalDate = LocalDate.now()) {
        var added = 0
        for (i in 1..AHEAD) {
            val d = from.plusDays(i.toLong())
            val have = _state.value.days[d]
            if (have != null && System.currentTimeMillis() - have.fetchedAt < FRESH_MS) continue
            val (day, errors) = mutex.withLock { fetchAny(s, d) }
            if (day == null) {
                EventLog.log("Zmanim", "Preload of $d failed: ${errors.joinToString("; ")}")
                break
            }
            _state.value = _state.value.copy(days = _state.value.days + (d to day))
            added++
        }
        if (added > 0) {
            EventLog.log("Zmanim", "Preloaded $added day(s); ${preloadedCount(from)} of the next $AHEAD days are on the tablet")
            save(context)
        }
    }

    /** How many of the [AHEAD] days after [from] are on the tablet. */
    fun preloadedCount(from: LocalDate = LocalDate.now()): Int =
        (1..AHEAD).count { _state.value.days.containsKey(from.plusDays(it.toLong())) }

    /**
     * Zmanim for any date, for the big calendar. Uses the preload when it has the day, otherwise
     * downloads it once and keeps it for this session. Throws with a readable message on failure.
     */
    suspend fun dayFor(context: Context, s: AppSettings, date: LocalDate): Day {
        cached(date)?.let { return it }
        val (d, errors) = mutex.withLock { fetchAny(s, date) }
        if (d == null) throw IllegalStateException(errors.joinToString("; ").ifBlank { "no zmanim source is set up" })
        if (locKey(s) == cacheLoc || cacheLoc.isEmpty()) {
            _state.value = _state.value.copy(days = _state.value.days + (date to d))
            save(context)
        }
        return d
    }

    /** Chosen source first, then the other one. Returns the day (or null) and the errors met. */
    private suspend fun fetchAny(s: AppSettings, date: LocalDate): Pair<Day?, List<String>> {
        val errors = mutableListOf<String>()
        val order = if (s.zSource == ZSource.CHABAD) listOf(ZSource.CHABAD, ZSource.HEBCAL) else listOf(ZSource.HEBCAL, ZSource.CHABAD)
        for (src in order) {
            try {
                val day = when (src) {
                    ZSource.CHABAD -> if (chabadReady(s)) fetchChabad(s, date) else { errors += "Chabad.org: no ZIP set"; null }
                    ZSource.HEBCAL -> if (s.weatherLat != null && s.weatherLon != null) fetchHebcal(s, date) else { errors += "Hebcal: no location"; null }
                }
                if (day != null && day.entries.isNotEmpty()) return day to errors
                if (day != null) errors += "${src.label}: no times returned"
            } catch (e: CancellationException) {
                // Not a source failure: before, a cancelled download was logged as "source failed", the other source
                // was tried on a cancelled job, and the card showed "...was cancelled" as the error.
                throw e
            } catch (e: Exception) {
                errors += "${src.label}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        return null to errors
    }

    // ---------------- Chabad.org ----------------

    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"

    private suspend fun fetchChabad(s: AppSettings, date: LocalDate): Day {
        val useCity = s.zCityId.isNotBlank()
        val id = (if (useCity) s.zCityId else s.zZip).trim()
        val type = if (useCity) 1 else 2
        val tdate = "${date.monthValue}-${date.dayOfMonth}-${date.year}"
        val slash = "${date.monthValue}/${date.dayOfMonth}/${date.year}"
        val host = "https://" + listOf("www", "chabad", "org").joinToString(".")
        val url = "$host/webservices/zmanim/zmanim/Get_Zmanim?locationid=${enc(id)}&locationtype=$type" +
            "&tdate=$tdate&aid=143790&startdate=${enc(slash)}&enddate=${enc(slash)}"
        val text = NetUtil.httpGet(
            url,
            mapOf(
                "Accept" to "application/json",
                "Accept-Language" to "en-US,en;q=0.9",
                "User-Agent" to UA,
                "X-User-Agent" to "$UA co_ajax/2.0",
                "Referer" to "$host/calendar/zmanim_cdo/locationid/$id/locationtype/$type/tdate/$tdate",
            )
        )
        val o = JSONObject(text)
        val days = o.optJSONArray("Days") ?: throw IllegalStateException("unexpected reply")
        val d0 = days.optJSONObject(0) ?: throw IllegalStateException("no day in reply")
        val out = LinkedHashMap<String, Entry>()
        val groups = d0.optJSONArray("TimeGroups") ?: JSONArray()
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            val gType = g.optString("ZmanType")
            if (gType == "ShaahZmanit") continue
            val gTitle = g.optString("Title")
            val gHe = g.optString("HebrewTitle").let { if (it == "null") "" else it }
            val items = g.optJSONArray("Items") ?: continue
            for (j in 0 until items.length()) {
                val it = items.optJSONObject(j) ?: continue
                val type2 = it.optString("ZmanType").ifBlank { gType }
                val t = parseAspNet(it.optString("Date")) ?: continue
                val isDefault = it.optBoolean("Default", items.length() == 1)
                val canon = CHABAD_KEYS[type2]
                val itemTitle = it.optString("Title").let { x -> if (x == "null") "" else x }
                if (canon != null && isDefault && canon !in out) {
                    out[canon] = Entry(canon, NAMES[canon]?.first ?: gTitle, NAMES[canon]?.second ?: gHe, t)
                } else {
                    // Other opinions are offered too, under their own keys.
                    val key = "c:$type2:${it.optInt("Order", j)}"
                    if (key !in out) {
                        val en = if (itemTitle.isNotBlank() && itemTitle != gTitle) "$gTitle – $itemTitle" else gTitle
                        out[key] = Entry(key, en, gHe, t)
                    }
                }
            }
        }
        val place = o.optString("LocationName").let { if (it == "null") "" else it }
        return Day(date, place, out.values.sortedBy { it.time }, "Chabad.org", System.currentTimeMillis())
    }

    private val aspNet = Regex("""/Date\((-?\d+)([+-]\d{4})?\)/""")

    private fun parseAspNet(s: String): LocalDateTime? {
        val m = aspNet.find(s) ?: return null
        val ms = m.groupValues[1].toLongOrNull() ?: return null
        val dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
        return if (dt.year < 1900) null else dt
    }

    // ---------------- Hebcal ----------------

    private suspend fun fetchHebcal(s: AppSettings, date: LocalDate): Day {
        val lat = s.weatherLat ?: throw IllegalStateException("no location")
        val lon = s.weatherLon ?: throw IllegalStateException("no location")
        val host = "https://" + listOf("www", "hebcal", "com").joinToString(".")
        val url = "$host/zmanim?cfg=json" +
            "&latitude=" + String.format(Locale.US, "%.5f", lat) +
            "&longitude=" + String.format(Locale.US, "%.5f", lon) +
            "&tzid=" + enc(TimeZone.getDefault().id) +
            "&date=$date"
        val o = JSONObject(NetUtil.httpGet(url))
        val times = o.optJSONObject("times") ?: throw IllegalStateException("unexpected reply")
        val out = LinkedHashMap<String, Entry>()
        val keys = times.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val canon = HEBCAL_KEYS[k] ?: continue
            val t = try {
                OffsetDateTime.parse(times.optString(k)).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
            } catch (_: Exception) { null } ?: continue
            out[canon] = Entry(canon, NAMES[canon]?.first ?: k, NAMES[canon]?.second ?: "", t)
        }
        return Day(date, s.weatherPlace.substringBefore(','), out.values.sortedBy { it.time }, "Hebcal", System.currentTimeMillis())
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------------- cache ----------------

    /** Saves today plus the preload. Keeps yesterday through a month ahead; drops the rest. */
    private fun save(context: Context) {
        try {
            val st = _state.value
            val today = LocalDate.now()
            val keep = st.days.values
                .filter { !it.date.isBefore(today.minusDays(1)) && !it.date.isAfter(today.plusDays(31)) }
                .sortedBy { it.date }
            val arr = JSONArray().also { a -> keep.forEach { a.put(dayToJson(it)) } }
            val ed = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE).edit()
            st.day?.let { ed.putString("day", dayToJson(it).toString()) }
            ed.putString("days", arr.toString()).putString("loc", cacheLoc).apply()
        } catch (_: Exception) {
        }
    }

    private fun dayToJson(d: Day): JSONObject = JSONObject()
        .put("date", d.date.toString()).put("place", d.place).put("source", d.source).put("at", d.fetchedAt)
        .put("entries", JSONArray().also { a ->
            d.entries.forEach { e -> a.put(JSONObject().put("k", e.key).put("en", e.en).put("he", e.he).put("t", e.time.toString())) }
        })

    private fun dayFromJson(o: JSONObject): Day {
        val a = o.getJSONArray("entries")
        val list = (0 until a.length()).map { i ->
            val e = a.getJSONObject(i)
            Entry(e.getString("k"), e.optString("en"), e.optString("he"), LocalDateTime.parse(e.getString("t")))
        }
        return Day(LocalDate.parse(o.getString("date")), o.optString("place"), list, o.optString("source"), o.optLong("at"))
    }
}
