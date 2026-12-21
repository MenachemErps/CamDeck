package app.camdeck.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

enum class PlayerEngine(val label: String) {
    VLC("VLC (recommended)"),
    EXO("ExoPlayer (alternative)")
}

enum class ScaleMode(val label: String) { FIT("Fit whole image"), FILL("Fill & crop") }

/** Which video decoder a camera uses. */
enum class DecoderMode(val label: String) {
    AUTO("Auto (hardware; software if it keeps freezing)"),
    HARDWARE("Hardware only"),
    SOFTWARE("Software only")
}

enum class LayoutMode(val label: String) { SIDE_PANEL("Camera + cards"), FULLSCREEN("Camera only") }

enum class PanelSide(val label: String) { RIGHT("Right"), LEFT("Left") }

/** Where a card (weather, calendar, widget...) is shown. */
enum class Placement(val label: String) {
    SIDE("Side panel"),
    TOP("Above camera"),
    BOTTOM("Below camera"),
    OFF("Hidden")
}

enum class ClockPlacement(val label: String) {
    TOP("Above camera"),
    BOTTOM("Below camera"),
    OFF("Hidden")
}

enum class OrientationMode(val label: String) {
    LANDSCAPE("Landscape (auto-flip)"),
    LANDSCAPE_LOCKED("Landscape (locked)"),
    PORTRAIT("Portrait (auto-flip)"),
    AUTO("Follow rotation")
}

/** Where one zman is shown. */
enum class ZSpot(val label: String) {
    UNDER_FEED("Under the camera"),
    CARD("Zmanim card"),
    CLOCK("Next to the time"),
    OFF("Not shown")
}

enum class ZSource(val label: String) { CHABAD("Chabad.org"), HEBCAL("Hebcal") }

enum class ZNames(val label: String) { ENGLISH("English names"), HEBREW("\u05E9\u05DE\u05D5\u05EA \u05D1\u05E2\u05D1\u05E8\u05D9\u05EA (Hebrew)") }

/** When the Hebrew date next to the clock moves to the next day. */
enum class HebChange(val label: String) {
    SHKIAH("At shkiah"),
    TZEIS("At tzeis hakochavim"),
    MIDNIGHT("At midnight")
}

/** Where the weather comes from. */
enum class WeatherSource(val label: String, val short: String) {
    NWS("US National Weather Service \u2014 free, US only", "National Weather Service"),
    GOOGLE("Google \u2014 needs an API key", "Google"),
    OPEN_METEO("Open-Meteo \u2014 free, worldwide", "Open-Meteo"),
}

/** Which vision model service reads scanned invitations. Only one key is used at a time. */
enum class VisionProvider(val label: String, val defaultModel: String) {
    OPENAI("OpenAI", "gpt-4o"),
    GEMINI("Google Gemini", "gemini-2.5-flash"),
    ANTHROPIC("Anthropic Claude", "claude-sonnet-4-5"),
    OPENROUTER("OpenRouter (many models, some free)", "google/gemini-2.5-flash"),
}

enum class Repeat(val label: String) { NONE("Once"), WEEKLY("Every week"), YEARLY("Every year") }

/**
 * An event added in CamDeck. CamDeck keeps its own copy (so it survives even without calendar
 * access) and mirrors it into the tablet's calendar as a backup ([phoneEventId], -1 = not yet).
 * Text is stored as-is (UTF-8 JSON), so Hebrew gershayim and geresh (the double and single quote marks) are kept exactly.
 */
data class CustomEvent(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val date: LocalDate = LocalDate.now(),
    val start: LocalTime? = null,      // null = all day
    val end: LocalTime? = null,
    val notes: String = "",
    val repeat: Repeat = Repeat.NONE,
    val showInClock: Boolean = true,   // red, next to the time and date
    val daysBefore: Int = 0,           // start showing next to the time this many days early
    val phoneEventId: Long = -1L,
    val location: String = "",
    val imagePath: String = "",        // scanned invitation, stored in the app's private files
    val hebrewDateRaw: String = "",    // Hebrew date exactly as printed on the invitation
) {
    /** True when this event happens on [d] (repeats included). */
    fun occursOn(d: LocalDate): Boolean = when (repeat) {
        Repeat.NONE -> d == date
        Repeat.WEEKLY -> !d.isBefore(date) && d.dayOfWeek == date.dayOfWeek
        Repeat.YEARLY -> !d.isBefore(date) && d.monthValue == date.monthValue && d.dayOfMonth == date.dayOfMonth
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("date", date.toString())
        .put("start", start?.toString() ?: "").put("end", end?.toString() ?: "")
        .put("notes", notes).put("repeat", repeat.name).put("showInClock", showInClock)
        .put("daysBefore", daysBefore).put("phoneEventId", phoneEventId)
        .put("location", location).put("imagePath", imagePath).put("hebrewDateRaw", hebrewDateRaw)

    companion object {
        fun fromJson(o: JSONObject): CustomEvent? = try {
            fun t(k: String): LocalTime? = o.optString(k, "").let { if (it.isBlank()) null else LocalTime.parse(it) }
            CustomEvent(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                title = o.optString("title"),
                date = LocalDate.parse(o.getString("date")),
                start = t("start"),
                end = t("end"),
                notes = o.optString("notes"),
                repeat = enumOr(o.optString("repeat"), Repeat.NONE),
                showInClock = o.optBoolean("showInClock", true),
                daysBefore = o.optInt("daysBefore", 0),
                phoneEventId = o.optLong("phoneEventId", -1L),
                location = o.optString("location", ""),
                imagePath = o.optString("imagePath", ""),
                hebrewDateRaw = o.optString("hebrewDateRaw", ""),
            )
        } catch (_: Exception) { null }
    }
}

internal inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
    try { if (name.isNullOrBlank()) default else enumValueOf<T>(name) } catch (_: Exception) { default }

data class CameraConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Camera",
    val url: String = "",
    val subUrl: String = "",          // optional lower-resolution stream used in the multi-camera grid
    val engine: PlayerEngine = PlayerEngine.VLC,
    val tcp: Boolean = true,          // RTP over TCP, same as cvlc --rtsp-tcp
    val latencyMs: Int = 500,         // network caching
    val scale: ScaleMode = ScaleMode.FIT,
    val audio: Boolean = false,
    val enabled: Boolean = true,
    val autoRtsp: Boolean = true,     // play rtsps:// links as rtsp:// (UniFi 7441 -> 7447)
    val decoder: DecoderMode = DecoderMode.AUTO,
    val username: String = "",        // for cameras that ask for a login; added to the stream address
    val password: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("url", url).put("subUrl", subUrl)
        .put("engine", engine.name).put("tcp", tcp).put("latencyMs", latencyMs)
        .put("scale", scale.name).put("audio", audio).put("enabled", enabled)
        .put("autoRtsp", autoRtsp).put("decoder", decoder.name)
        .put("username", username).put("password", password)

    companion object {
        fun fromJson(o: JSONObject): CameraConfig {
            val d = CameraConfig()
            return CameraConfig(
                id = o.optString("id", d.id).ifBlank { d.id },
                name = o.optString("name", d.name),
                url = o.optString("url", ""),
                subUrl = o.optString("subUrl", ""),
                engine = enumOr(o.optString("engine"), d.engine),
                tcp = o.optBoolean("tcp", d.tcp),
                latencyMs = o.optInt("latencyMs", d.latencyMs),
                scale = enumOr(o.optString("scale"), d.scale),
                audio = o.optBoolean("audio", d.audio),
                enabled = o.optBoolean("enabled", d.enabled),
                autoRtsp = o.optBoolean("autoRtsp", d.autoRtsp),
                decoder = enumOr(o.optString("decoder"), d.decoder),
                username = o.optString("username", ""),
                password = o.optString("password", ""),
            )
        }
    }
}

data class WidgetSlot(val id: Int, val heightDp: Int, val placement: Placement = Placement.SIDE)

/** One zman the user chose to show. [key] is a DailyZmanim key; a blank [label] means the automatic name. */
data class ZField(val key: String, val spot: ZSpot = ZSpot.UNDER_FEED, val label: String = "") {
    fun toJson(): JSONObject = JSONObject().put("key", key).put("spot", spot.name).put("label", label)

    companion object {
        fun fromJson(o: JSONObject): ZField? {
            val k = o.optString("key", "")
            if (k.isBlank()) return null
            return ZField(k, enumOr(o.optString("spot"), ZSpot.UNDER_FEED), o.optString("label", ""))
        }
    }
}

/** What a settings file that has no list of zmanim says (an old file or backup): eleven times next to the clock, as it always did. */
val DEFAULT_ZFIELDS: List<ZField> =
    listOf("alos", "netz", "shma", "tefila", "chatzos", "minchaGedola", "plag", "shkiah", "tzeis", "nextCandles", "nextHavdalah")
        .map { ZField(it, ZSpot.CLOCK) }

/**
 * The zmanim a new install starts with: the four on the owner's own Zmanim card (Dec 14), dawn, the end of the time for the Shema, midday and
 * sunset, all on the card (the starter home screen has the card at the bottom, [HomeLayout.starter]). Only [AppSettings]' own default; a settings
 * file or backup that has no list still gets [DEFAULT_ZFIELDS], and a saved list is used as it is. A new install also has the card itself
 * switched on ([AppSettings.zPlacement]), so the four times still have somewhere to show if the Zmanim tile is later removed or the classic
 * layout is used.
 */
val STARTER_ZFIELDS: List<ZField> = listOf("alos", "shma", "chatzos", "shkiah").map { ZField(it, ZSpot.CARD) }

private fun intMapToJson(m: Map<String, Int>): JSONObject = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v) } }

private fun intMapFromJson(o: JSONObject?): Map<String, Int> {
    if (o == null) return emptyMap()
    val out = mutableMapOf<String, Int>()
    val it = o.keys()
    while (it.hasNext()) { val k = it.next(); out[k] = o.optInt(k) }
    return out
}

data class AppSettings(
    val cameras: List<CameraConfig> = emptyList(),
    val stallTimeoutSec: Int = 15,
    val periodicRestartHours: Int = 0,
    val showCameraLabels: Boolean = true,
    val freezeWarnSec: Int = 3,           // picture older than this = NOT LIVE

    val layout: LayoutMode = LayoutMode.SIDE_PANEL,
    val panelSide: PanelSide = PanelSide.RIGHT,
    val panelWidthPct: Int = 32,
    val stripHeightDp: Int = 200,        // max height of cards placed above/below the camera
    val orientation: OrientationMode = OrientationMode.LANDSCAPE,

    val clockPlacement: ClockPlacement = ClockPlacement.TOP,
    val use24h: Boolean = false,
    val showSeconds: Boolean = false,
    val showHebrewDate: Boolean = true,

    val nightDim: Boolean = false,
    val nightStartHour: Int = 23,
    val nightEndHour: Int = 6,
    val nightBrightnessPct: Int = 5,
    val dayBrightnessPct: Int = 0,      // 0 = follow system brightness

    val weatherPlacement: Placement = Placement.SIDE,
    val weatherPlace: String = "",
    val weatherLat: Double? = null,
    val weatherLon: Double? = null,
    val fahrenheit: Boolean = true,
    val weatherSource: WeatherSource = WeatherSource.NWS,
    val googleWeatherKey: String = "",

    val monthPlacement: Placement = Placement.SIDE,
    val hebrewLetters: Boolean = true,   // Hebrew day numbers as letters

    val agendaPlacement: Placement = Placement.OFF,
    val calendarIds: Set<Long> = emptySet(),   // empty = all visible calendars
    val calendarDays: Int = 7,

    val zmanimPlacement: Placement = Placement.OFF,   // old Shabbos card, no longer shown (kept for old backups)
    val candleMinutes: Int = 18,

    // Daily zmanim (Chabad.org or Hebcal, free, no key)
    val zSource: ZSource = ZSource.HEBCAL,
    val zZip: String = "",
    val zCityId: String = "",
    val zNames: ZNames = ZNames.ENGLISH,
    val zFields: List<ZField> = STARTER_ZFIELDS,
    // The optional Zmanim card. A new install has it on (the starter zmanim are all on the card); a saved settings file or backup that has
    // no value for it still means off (see fromJson), so nothing changes for a tablet that already has settings.
    val zPlacement: Placement = Placement.SIDE,
    val zDimPast: Boolean = true,
    val zFeedTextSp: Int = 15,

    // Card sizes. Keys: weather, month, agenda, zmanim. Height 0 = automatic.
    val cardHeights: Map<String, Int> = emptyMap(),   // dp, side panel
    val cardWidths: Map<String, Int> = emptyMap(),    // relative width x10, above/below the camera
    val monthShowList: Boolean = true,                // holiday list under the month grid
    val monthListCandles: Boolean = true,             // candle lighting / havdalah in that list
    val monthCompactHeader: Boolean = true,           // no month title when the clock already shows the date
    val hebrewDateHebrew: Boolean = false,            // Hebrew date in Hebrew letters
    val artwork: ArtworkOptions = ArtworkOptions(),
    val clockShowParsha: Boolean = true,              // parsha + today's holiday next to the date
    val zFeedOverlay: Boolean = true,                 // zmanim drawn over the bottom of the video
    val hebChange: HebChange = HebChange.SHKIAH,
    val hebNightLabel: Boolean = true,                // "Night of" once the date has moved
    val homeReturnSec: Int = 90,                      // back to the main screen after this long untouched (0 = never)
    val customEvents: List<CustomEvent> = emptyList(),
    val eventsCalendarId: Long = -1L,                 // tablet calendar used as backup (-1 = CamDeck's own)
    val eventsInClock: Boolean = true,
    // Invitation scanner (one outbound vision API key, never exported or logged)
    val visionProvider: VisionProvider = VisionProvider.OPENAI,
    val visionModel: String = "",                     // blank = the provider's default
    val visionKey: String = "",
    val calScanIcon: Boolean = true,                  // small camera icon on the month calendar card
    val inviteLastFirst: Boolean = true,              // scanned titles: "Cohen Moshe & Levi Sarah"

    val widgets: List<WidgetSlot> = emptyList(),
    val widgetsInteractive: Boolean = false,   // locked: widgets are display-only

    val pin: String = "",
    val startOnBoot: Boolean = true,
    val autoReturn: Boolean = true,
    val autoReturnSeconds: Int = 30,
    val autoLockTask: Boolean = true,
    val alwaysHoldWifiLock: Boolean = true,

    val updateRepo: String = "MenachemErps/CamDeck",
    val updateToken: String = "",
    val autoUpdate: Boolean = false,
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("cameras", JSONArray().also { a -> cameras.forEach { a.put(it.toJson()) } })
        o.put("stallTimeoutSec", stallTimeoutSec).put("periodicRestartHours", periodicRestartHours)
        o.put("showCameraLabels", showCameraLabels).put("freezeWarnSec", freezeWarnSec)
        o.put("layout", layout.name).put("panelSide", panelSide.name).put("panelWidthPct", panelWidthPct)
        o.put("stripHeightDp", stripHeightDp).put("orientation", orientation.name)
        o.put("clockPlacement", clockPlacement.name).put("use24h", use24h)
        o.put("showSeconds", showSeconds).put("showHebrewDate", showHebrewDate)
        o.put("nightDim", nightDim).put("nightStartHour", nightStartHour).put("nightEndHour", nightEndHour)
        o.put("nightBrightnessPct", nightBrightnessPct).put("dayBrightnessPct", dayBrightnessPct)
        o.put("weatherPlacement", weatherPlacement.name).put("weatherPlace", weatherPlace)
        weatherLat?.let { o.put("weatherLat", it) }
        weatherLon?.let { o.put("weatherLon", it) }
        o.put("fahrenheit", fahrenheit).put("weatherSource", weatherSource.name).put("googleWeatherKey", googleWeatherKey)
        o.put("monthPlacement", monthPlacement.name).put("hebrewLetters", hebrewLetters)
        o.put("agendaPlacement", agendaPlacement.name)
        o.put("calendarIds", JSONArray().also { a -> calendarIds.forEach { a.put(it) } })
        o.put("calendarDays", calendarDays)
        o.put("zmanimPlacement", zmanimPlacement.name).put("candleMinutes", candleMinutes)
        o.put("zSource", zSource.name).put("zZip", zZip).put("zCityId", zCityId).put("zNames", zNames.name)
        o.put("zFields", JSONArray().also { a -> zFields.forEach { a.put(it.toJson()) } })
        o.put("zPlacement", zPlacement.name).put("zDimPast", zDimPast).put("zFeedTextSp", zFeedTextSp)
        o.put("cardHeights", intMapToJson(cardHeights)).put("cardWidths", intMapToJson(cardWidths))
        o.put("monthShowList", monthShowList).put("monthListCandles", monthListCandles)
        o.put("monthCompactHeader", monthCompactHeader).put("hebrewDateHebrew", hebrewDateHebrew)
        o.put("artwork", artwork.toJson())
        o.put("clockShowParsha", clockShowParsha).put("zFeedOverlay", zFeedOverlay)
        o.put("hebChange", hebChange.name).put("hebNightLabel", hebNightLabel).put("homeReturnSec", homeReturnSec)
        o.put("customEvents", JSONArray().also { a -> customEvents.forEach { a.put(it.toJson()) } })
        o.put("eventsCalendarId", eventsCalendarId).put("eventsInClock", eventsInClock)
        o.put("visionProvider", visionProvider.name).put("visionModel", visionModel).put("visionKey", visionKey)
        o.put("calScanIcon", calScanIcon).put("inviteLastFirst", inviteLastFirst)
        o.put("widgets", JSONArray().also { a ->
            widgets.forEach {
                a.put(JSONObject().put("id", it.id).put("heightDp", it.heightDp).put("placement", it.placement.name))
            }
        })
        o.put("widgetsInteractive", widgetsInteractive)
        o.put("pin", pin).put("startOnBoot", startOnBoot).put("autoReturn", autoReturn)
        o.put("autoReturnSeconds", autoReturnSeconds).put("autoLockTask", autoLockTask)
        o.put("alwaysHoldWifiLock", alwaysHoldWifiLock)
        o.put("updateRepo", updateRepo).put("updateToken", updateToken).put("autoUpdate", autoUpdate)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings {
            val d = AppSettings()
            val cams = mutableListOf<CameraConfig>()
            o.optJSONArray("cameras")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { cams += CameraConfig.fromJson(it) }
            }
            val calIds = mutableSetOf<Long>()
            o.optJSONArray("calendarIds")?.let { a -> for (i in 0 until a.length()) calIds += a.optLong(i) }
            val widgets = mutableListOf<WidgetSlot>()
            o.optJSONArray("widgets")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                    widgets += WidgetSlot(
                        it.optInt("id"),
                        it.optInt("heightDp", 160),
                        enumOr(it.optString("placement"), Placement.SIDE)
                    )
                }
            }
            val zArr = o.optJSONArray("zFields")
            val zFields = if (zArr == null) DEFAULT_ZFIELDS else {
                val l = mutableListOf<ZField>()
                for (i in 0 until zArr.length()) zArr.optJSONObject(i)?.let { j -> ZField.fromJson(j)?.let { l += it } }
                l
            }
            val evs = mutableListOf<CustomEvent>()
            o.optJSONArray("customEvents")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { j -> CustomEvent.fromJson(j)?.let { evs += it } }
            }
            return AppSettings(
                cameras = cams,
                stallTimeoutSec = o.optInt("stallTimeoutSec", d.stallTimeoutSec),
                periodicRestartHours = o.optInt("periodicRestartHours", d.periodicRestartHours),
                showCameraLabels = o.optBoolean("showCameraLabels", d.showCameraLabels),
                freezeWarnSec = o.optInt("freezeWarnSec", d.freezeWarnSec),
                layout = enumOr(o.optString("layout"), d.layout),
                panelSide = enumOr(o.optString("panelSide"), d.panelSide),
                panelWidthPct = o.optInt("panelWidthPct", d.panelWidthPct),
                stripHeightDp = o.optInt("stripHeightDp", d.stripHeightDp),
                orientation = enumOr(o.optString("orientation"), d.orientation),
                clockPlacement = enumOr(o.optString("clockPlacement"), d.clockPlacement),
                use24h = o.optBoolean("use24h", d.use24h),
                showSeconds = o.optBoolean("showSeconds", d.showSeconds),
                showHebrewDate = o.optBoolean("showHebrewDate", d.showHebrewDate),
                nightDim = o.optBoolean("nightDim", d.nightDim),
                nightStartHour = o.optInt("nightStartHour", d.nightStartHour),
                nightEndHour = o.optInt("nightEndHour", d.nightEndHour),
                nightBrightnessPct = o.optInt("nightBrightnessPct", d.nightBrightnessPct),
                dayBrightnessPct = o.optInt("dayBrightnessPct", d.dayBrightnessPct),
                weatherPlacement = enumOr(o.optString("weatherPlacement"), d.weatherPlacement),
                weatherPlace = o.optString("weatherPlace", "").ifBlank { d.weatherPlace },
                weatherLat = if (o.has("weatherLat")) o.optDouble("weatherLat") else d.weatherLat,
                weatherLon = if (o.has("weatherLon")) o.optDouble("weatherLon") else d.weatherLon,
                fahrenheit = o.optBoolean("fahrenheit", d.fahrenheit),
                weatherSource = enumOr(o.optString("weatherSource"), d.weatherSource),
                googleWeatherKey = o.optString("googleWeatherKey", d.googleWeatherKey),
                monthPlacement = enumOr(o.optString("monthPlacement"), d.monthPlacement),
                hebrewLetters = o.optBoolean("hebrewLetters", d.hebrewLetters),
                agendaPlacement = enumOr(o.optString("agendaPlacement"), d.agendaPlacement),
                calendarIds = calIds,
                calendarDays = o.optInt("calendarDays", d.calendarDays),
                zmanimPlacement = enumOr(o.optString("zmanimPlacement"), d.zmanimPlacement),
                candleMinutes = o.optInt("candleMinutes", d.candleMinutes),
                zSource = enumOr(o.optString("zSource"), d.zSource),
                zZip = o.optString("zZip", d.zZip),
                zCityId = o.optString("zCityId", d.zCityId),
                zNames = enumOr(o.optString("zNames"), d.zNames),
                zFields = zFields,
                // Not d.zPlacement: a saved file or backup with no value for the card has always meant off, and still does.
                zPlacement = enumOr(o.optString("zPlacement"), Placement.OFF),
                zDimPast = o.optBoolean("zDimPast", d.zDimPast),
                zFeedTextSp = o.optInt("zFeedTextSp", d.zFeedTextSp),
                cardHeights = intMapFromJson(o.optJSONObject("cardHeights")),
                cardWidths = intMapFromJson(o.optJSONObject("cardWidths")),
                monthShowList = o.optBoolean("monthShowList", d.monthShowList),
                monthListCandles = o.optBoolean("monthListCandles", d.monthListCandles),
                monthCompactHeader = o.optBoolean("monthCompactHeader", d.monthCompactHeader),
                hebrewDateHebrew = o.optBoolean("hebrewDateHebrew", d.hebrewDateHebrew),
                artwork = ArtworkOptions.fromJson(o.optJSONObject("artwork")),
                clockShowParsha = o.optBoolean("clockShowParsha", d.clockShowParsha),
                zFeedOverlay = o.optBoolean("zFeedOverlay", d.zFeedOverlay),
                hebChange = enumOr(o.optString("hebChange"), d.hebChange),
                hebNightLabel = o.optBoolean("hebNightLabel", d.hebNightLabel),
                homeReturnSec = o.optInt("homeReturnSec", d.homeReturnSec),
                customEvents = evs,
                eventsCalendarId = o.optLong("eventsCalendarId", d.eventsCalendarId),
                eventsInClock = o.optBoolean("eventsInClock", d.eventsInClock),
                visionProvider = enumOr(o.optString("visionProvider"), d.visionProvider),
                visionModel = o.optString("visionModel", d.visionModel),
                visionKey = o.optString("visionKey", d.visionKey),
                calScanIcon = o.optBoolean("calScanIcon", d.calScanIcon),
                inviteLastFirst = o.optBoolean("inviteLastFirst", d.inviteLastFirst),
                widgets = widgets,
                widgetsInteractive = o.optBoolean("widgetsInteractive", d.widgetsInteractive),
                pin = o.optString("pin", d.pin),
                startOnBoot = o.optBoolean("startOnBoot", d.startOnBoot),
                autoReturn = o.optBoolean("autoReturn", d.autoReturn),
                autoReturnSeconds = o.optInt("autoReturnSeconds", d.autoReturnSeconds),
                autoLockTask = o.optBoolean("autoLockTask", d.autoLockTask),
                alwaysHoldWifiLock = o.optBoolean("alwaysHoldWifiLock", d.alwaysHoldWifiLock),
                updateRepo = o.optString("updateRepo", "").ifBlank { d.updateRepo },
                updateToken = o.optString("updateToken", d.updateToken),
                autoUpdate = o.optBoolean("autoUpdate", d.autoUpdate),
            )
        }
    }
}
