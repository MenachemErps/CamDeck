package app.camdeck.ui

/**
 * How Settings is organised: groups of pages, as the list on the left shows them. Pure (no Compose), so it is unit tested.
 *
 * The names matter: many texts in the app say "Settings \u2192 Cameras \u2192 UniFi detections" or "Settings \u2192 Always on \u2192 Pin & lock". A group is the
 * first name and a page the second, so those texts stay true. Before changing a title or a group, search the app for the old path. A setting that
 * a text sends people to must be on the page the text names: the town is chosen on the Weather page (the weather tile and the lighting screens say
 * "Settings \u2192 Weather") and also on the Location page.
 */
enum class SettingsPage(val key: String, val group: String, val title: String) {
    LAYOUT("layout", "Display", "Screen layout"),
    CLOCK("clock", "Display", "Clock & Hebrew date"),
    COLORS("colors", "Display", "Colors"),
    WIDGETS("widgets", "Display", "Widgets"),

    CAMERAS("cameras", "Cameras", "Your cameras"),
    DETECTIONS("detections", "Cameras", "Detections"),
    UNIFI("unifi", "Cameras", "UniFi detections"),
    MOTION("motion", "Cameras", "Movement detection on this tablet"),
    PIP("pip", "Cameras", "Small second camera"),

    MONTH("month", "Calendar & events", "Month calendar"),
    EVENTS("events", "Calendar & events", "Your events"),
    INVITES("invites", "Calendar & events", "Invitation scanner"),
    TABLET_CAL("tabletcal", "Calendar & events", "Tablet calendar"),

    ZMANIM("zmanim", "Zmanim & weather", "Zmanim"),
    WEATHER("weather", "Zmanim & weather", "Weather"),
    LOCATION("location", "Zmanim & weather", "Location"),

    MUSIC("music", "Media & AI", "Music"),
    PHOTOS("photos", "Media & AI", "Photos"),
    AI("ai", "Media & AI", "AI & API keys"),

    STAY("stay", "Always on", "Stay on screen"),
    PINS("pins", "Always on", "Pin & lock"),
    OWNER("owner", "Always on", "Device owner"),

    UPDATES("updates", "Device & maintenance", "Updates"),
    BACKUP("backup", "Device & maintenance", "Backup"),
    DIAGNOSTICS("diagnostics", "Device & maintenance", "Diagnostics"),
    PAUSED("paused", "Device & maintenance", "Paused features"),
    ABOUT("about", "Device & maintenance", "About");

    /** "Cameras \u2192 UniFi detections": where the page is, in the words the rest of the app uses. */
    val path: String get() = group + " \u2192 " + title

    companion object {
        /** The page saved under [key], or null for anything else (a key from an older version, nothing saved). */
        fun of(key: String?): SettingsPage? = entries.firstOrNull { it.key == key }

        /** The pages by group, in the order of the list on the left. */
        fun groups(): List<Pair<String, List<SettingsPage>>> = entries.groupBy { it.group }.toList()
    }
}

/** One thing that can be found by the search: a setting (or a page), the page it is on and extra words people might type. */
class SettingsEntry(val page: SettingsPage, val label: String, val words: String = "")

/**
 * What the search knows. Every page is in it by its own name, and so are the settings people look for. A setting that isn't listed is still on
 * its page; the list only has to be good enough to find the page. Labels are what the screen says, so a search for what is on the screen works.
 *
 * Dec 16: added what the settings gained today: Main color and the color wheel, the "separately" switches for colors and text size, the Material 3
 * fact and vort buttons, and the Zemer NAS buttons (Check the NAS for missing songs, Convert to MP3, Recopy as MP3, Add covers to MP3s, Copy the Ogg).
 */
object SettingsIndex {
    private fun e(page: SettingsPage, label: String, words: String = "") = SettingsEntry(page, label, words)

    val all: List<SettingsEntry> = SettingsPage.entries.map { SettingsEntry(it, it.title, it.group) } + listOf(
        // Display
        e(SettingsPage.LAYOUT, "Material 3 Expressive", "appearance dashboard spacing automatic compact standard preset theme wallpaper colors pixel dark light ocean forest amoled warm"),
        e(SettingsPage.LAYOUT, "Home screen grid", "edit tiles move resize presets undo tidy layouts"),
        e(SettingsPage.LAYOUT, "Card order", "classic side panel order"),
        e(SettingsPage.LAYOUT, "Shabbos & Yom Tov layout", "second layout weekday"),
        e(SettingsPage.LAYOUT, "Clock text", "text size font bigger smaller dashboard detail"),
        e(SettingsPage.LAYOUT, "All text", "text size font bigger smaller larger default one size everything"),
        e(SettingsPage.LAYOUT, "Set each area's size separately", "text size dashboard settings detail views tiles clock lines each own"),
        e(SettingsPage.LAYOUT, "Orientation", "landscape portrait rotate"),
        e(SettingsPage.LAYOUT, "Classic layout", "side panel width cards above below camera"),
        e(SettingsPage.LAYOUT, "Classic card sizes", "height width reset"),
        e(SettingsPage.LAYOUT, "Daytime brightness", "screen backlight"),
        e(SettingsPage.LAYOUT, "Dim at night", "night starts ends brightness backlight"),
        e(SettingsPage.CLOCK, "24-hour time", "12 hour am pm"),
        e(SettingsPage.CLOCK, "Show seconds"),
        e(SettingsPage.CLOCK, "Show the Hebrew date", "hebrew"),
        e(SettingsPage.CLOCK, "In Hebrew letters", "hebrew names parsha holiday"),
        e(SettingsPage.CLOCK, "Moves to the next day", "hebrew date shkiah tzeis midnight rollover"),
        e(SettingsPage.CLOCK, "Say when it's the evening date", "night label"),
        e(SettingsPage.CLOCK, "This week's parsha and today's holiday", "parsha holiday"),
        e(SettingsPage.CLOCK, "Clock bar", "placement classic"),
        e(SettingsPage.COLORS, "Main color", "all parts together one color theme clock calendar zmanim card"),
        e(SettingsPage.COLORS, "Color each part separately", "each own card switch time hebrew events calendar zmanim"),
        e(SettingsPage.COLORS, "Color wheel", "pick any color dot drag hue custom palette"),
        e(SettingsPage.COLORS, "Tile background", "month calendar accent color"),
        e(SettingsPage.COLORS, "Holiday days", "month calendar color"),
        e(SettingsPage.COLORS, "Shabbos days", "month calendar saturday tile color"),
        e(SettingsPage.COLORS, "Today", "month calendar today tile color"),
        e(SettingsPage.COLORS, "Time and date", "clock block color"),
        e(SettingsPage.COLORS, "Hebrew date block", "clock color"),
        e(SettingsPage.COLORS, "Card background", "zmanim color"),
        e(SettingsPage.COLORS, "Time boxes", "zmanim color chips"),
        e(SettingsPage.COLORS, "Next time", "zmanim color"),
        e(SettingsPage.COLORS, "Transparency", "strength opacity see-through solid fade"),
        e(SettingsPage.COLORS, "Brightness", "lighter darker shade color tile"),
        e(SettingsPage.COLORS, "Saturation", "colorful gray shade color tile"),
        e(SettingsPage.COLORS, "Text color", "ink font numbers light dark custom"),
        e(SettingsPage.COLORS, "Custom color", "hex"),
        e(SettingsPage.COLORS, "Reset all colors"),
        e(SettingsPage.WIDGETS, "Add widget", "android widgets provider remove"),
        e(SettingsPage.WIDGETS, "Allow tapping widgets", "interactive display only"),

        // Cameras
        e(SettingsPage.CAMERAS, "Add camera", "new stream"),
        e(SettingsPage.CAMERAS, "Stream URL", "rtsp rtsps link address"),
        e(SettingsPage.CAMERAS, "Camera login", "username password"),
        e(SettingsPage.CAMERAS, "Low-res stream for the grid", "sub stream substream"),
        e(SettingsPage.CAMERAS, "Auto-convert RTSPS to RTSP", "7441 7447 srtp unifi"),
        e(SettingsPage.CAMERAS, "Player engine", "vlc exoplayer"),
        e(SettingsPage.CAMERAS, "Video decoder", "hardware software freezing"),
        e(SettingsPage.CAMERAS, "RTSP over TCP", "udp wifi"),
        e(SettingsPage.CAMERAS, "Buffer (latency)", "delay lag"),
        e(SettingsPage.CAMERAS, "Play audio", "sound"),
        e(SettingsPage.CAMERAS, "Show on display", "hide camera"),
        e(SettingsPage.CAMERAS, "Restart a frozen stream after", "stall freeze reconnect"),
        e(SettingsPage.CAMERAS, "Show NOT LIVE", "frozen picture banner red frame"),
        e(SettingsPage.CAMERAS, "Preventive refresh", "restart hours"),
        e(SettingsPage.CAMERAS, "Show camera name and LIVE badge", "label"),
        e(SettingsPage.DETECTIONS, "Show UniFi detections", "protect strip events person sources"),
        e(SettingsPage.DETECTIONS, "People only", "vehicles animals packages motion doorbell"),
        e(SettingsPage.DETECTIONS, "Strip on the left or right", "side detections"),
        e(SettingsPage.DETECTIONS, "Keep each detection for", "24 hours minutes how long"),
        e(SettingsPage.DETECTIONS, "Most shown at once", "how many 30 detections"),
        e(SettingsPage.DETECTIONS, "Close the big picture after", "seconds scroll back"),
        e(SettingsPage.DETECTIONS, "Several detections for one visit", "first latest duplicate twice skip duplicate photos"),
        e(SettingsPage.DETECTIONS, "Show one picture when both see the same moment", "unifi and tablet both sources combine duplicate skip"),
        e(SettingsPage.DETECTIONS, "Count them as the same moment when they are within", "seconds window few seconds"),
        e(SettingsPage.DETECTIONS, "Show: UniFi's, the tablet's or whichever came first", "prefer pick which one stays"),
        e(SettingsPage.UNIFI, "Show UniFi detections", "protect strip events person"),
        e(SettingsPage.UNIFI, "Console address", "ip host protect"),
        e(SettingsPage.UNIFI, "Protect API key", "token"),
        e(SettingsPage.UNIFI, "Test connection", "console"),
        e(SettingsPage.UNIFI, "Live status", "events skipped received"),
        e(SettingsPage.UNIFI, "People only", "vehicles animals packages motion doorbell"),
        e(SettingsPage.UNIFI, "Accept the console's own certificate", "self-signed ssl"),
        e(SettingsPage.UNIFI, "Detections on a camera", "link protect camera"),
        e(SettingsPage.UNIFI, "Add cameras from Protect", "import streams"),
        e(SettingsPage.MOTION, "Detect movement", "motion on this tablet"),
        e(SettingsPage.MOTION, "Sensitivity", "low high"),
        e(SettingsPage.MOTION, "Check the picture every", "seconds how often"),
        e(SettingsPage.MOTION, "Quiet time after a detection", "cooldown"),
        e(SettingsPage.MOTION, "Where to watch", "zone line crossing draw"),
        e(SettingsPage.MOTION, "Get a picture now", "zone editor draw"),
        e(SettingsPage.MOTION, "Remove a zone", "zones look box area delete one at a time clear"),
        e(SettingsPage.MOTION, "What moved", "ml kit person animal vehicle plants shadows"),
        e(SettingsPage.MOTION, "Tell what moved", "person animal vehicle ml kit"),
        e(SettingsPage.MOTION, "Show animals", "animal animals pets dog cat wildlife hide false"),
        e(SettingsPage.MOTION, "Call it an animal only when at least", "how sure percent percentage confidence animal threshold"),
        e(SettingsPage.MOTION, "Zoom the small picture onto the movement", "crop"),
        e(SettingsPage.MOTION, "Ignore movement that is only plants, shadows or objects", "filter"),
        e(SettingsPage.PIP, "Corner and size", "picture in picture second camera"),
        e(SettingsPage.PIP, "Shrink the enlarged picture after", "seconds"),

        // Calendar & events
        e(SettingsPage.MONTH, "Month calendar tile", "placement hebrew dots holidays"),
        e(SettingsPage.MONTH, "Upcoming events: days ahead", "agenda list"),
        e(SettingsPage.MONTH, "Hebrew day numbers in letters"),
        e(SettingsPage.MONTH, "Hide the month title", "compact header"),
        e(SettingsPage.MONTH, "List of upcoming days under the grid", "holidays rosh chodesh"),
        e(SettingsPage.MONTH, "Include candle lighting & havdalah in that list"),
        e(SettingsPage.EVENTS, "Add event", "new appointment wedding"),
        e(SettingsPage.EVENTS, "Show events in red next to the time", "clock reminders days before"),
        e(SettingsPage.EVENTS, "Invitation photo", "picture of an event"),
        e(SettingsPage.INVITES, "Titles: family names only", "wedding bar mitzvah groom"),
        e(SettingsPage.INVITES, "Test: English reader on the tablet (Aa)", "ocr scan without ai"),
        e(SettingsPage.INVITES, "Scan an invitation", "photo ai camera"),
        e(SettingsPage.TABLET_CAL, "Calendar access", "permission read write"),
        e(SettingsPage.TABLET_CAL, "Back up CamDeck events to", "google samsung calendar copy"),
        e(SettingsPage.TABLET_CAL, "Show these calendars", "which calendars"),
        e(SettingsPage.TABLET_CAL, "Calendar sync", "copies duplicate"),

        // Zmanim & weather
        e(SettingsPage.ZMANIM, "Zmanim card", "times where shown clock camera"),
        e(SettingsPage.ZMANIM, "Shabbos ends, minutes after shkiah", "motzei havdalah 72 tzeis"),
        e(SettingsPage.ZMANIM, "Candle lighting", "minutes before shkiah"),
        e(SettingsPage.ZMANIM, "Zmanim source", "hebcal chabad.org zip"),
        e(SettingsPage.ZMANIM, "Kids button", "fact children"),
        e(SettingsPage.ZMANIM, "Fact of the day", "torah ai"),
        e(SettingsPage.ZMANIM, "Friday vort", "parsha dvar torah"),
        e(SettingsPage.ZMANIM, "Material 3 style buttons", "fact vort kids lightbulb scroll star icons tonal round"),
        e(SettingsPage.WEATHER, "Weather source", "national weather service google open-meteo key"),
        e(SettingsPage.WEATHER, "Weather card", "placement forecast"),
        e(SettingsPage.WEATHER, "Units", "fahrenheit celsius mph kmh inches"),
        e(SettingsPage.WEATHER, "Search town or city", "location town weather holidays candle lighting"),
        e(SettingsPage.LOCATION, "Search town or city", "weather zmanim holidays candle lighting"),
        e(SettingsPage.LOCATION, "Town or city", "place latitude longitude"),

        // Media & AI
        e(SettingsPage.MUSIC, "Network shares", "smb server share login encryption nas"),
        e(SettingsPage.MUSIC, "Shabbos music lock", "yom tov block margins"),
        e(SettingsPage.MUSIC, "Zemer", "approved artists remote"),
        e(SettingsPage.MUSIC, "Zemer PIN", "unlock"),
        e(SettingsPage.MUSIC, "Zemer downloads to the NAS", "copy songs network server share folder album cover"),
        e(SettingsPage.MUSIC, "Copy now", "zemer nas songs run"),
        e(SettingsPage.MUSIC, "Check the NAS for missing songs", "recheck removed deleted moved files forget copied zemer"),
        e(SettingsPage.MUSIC, "Convert to MP3", "ogg 256 kbps tags cover artist album zemer nas"),
        e(SettingsPage.MUSIC, "Recopy as MP3", "redo ogg songs already on the nas remove old ogg keep"),
        e(SettingsPage.MUSIC, "Add covers to MP3s that have none", "picture album art cover jpg tag retag"),
        e(SettingsPage.MUSIC, "Copy the Ogg when a song can't be made into an MP3", "fallback waits on the tablet try them again no audio"),
        e(SettingsPage.MUSIC, "Try them again", "songs couldn't be made into mp3s waiting on the tablet"),
        e(SettingsPage.MUSIC, "Quick check for MP3s", "read back wifi faster nas"),
        e(SettingsPage.MUSIC, "Remove from the tablet after copying", "delete songs free space nas zemer"),
        e(SettingsPage.PHOTOS, "Photo source", "immich folder network tablet"),
        e(SettingsPage.PHOTOS, "Immich server", "api key address"),
        e(SettingsPage.PHOTOS, "Folder on a network share", "pictures smb"),
        e(SettingsPage.PHOTOS, "Folder on this tablet", "pictures picker"),
        e(SettingsPage.PHOTOS, "Same Hebrew date in earlier years", "which photos memories"),
        e(SettingsPage.PHOTOS, "Pictures from", "week fallback"),
        e(SettingsPage.PHOTOS, "Hidden pictures", "hide a picture show all again"),
        e(SettingsPage.PHOTOS, "Private album", "never shown stop using it"),
        e(SettingsPage.PHOTOS, "Photo check", "swimwear bath filter"),
        e(SettingsPage.PHOTOS, "Picture labels", "ml kit info"),
        e(SettingsPage.PHOTOS, "Refresh now", "preload download"),
        e(SettingsPage.AI, "AI key", "openai gemini anthropic openrouter vision"),
        e(SettingsPage.AI, "Backup AI keys", "rest scan limit"),

        // Always on
        e(SettingsPage.STAY, "Go back to the main screen after no touch for", "auto return home"),
        e(SettingsPage.STAY, "Start on boot", "reboot startup"),
        e(SettingsPage.STAY, "Bring CamDeck back if another app stays open", "tapo watchdog come back"),
        e(SettingsPage.STAY, "Use CamDeck as the Home app", "launcher default"),
        e(SettingsPage.STAY, "Display over other apps", "overlay permission"),
        e(SettingsPage.STAY, "Battery: Unrestricted", "optimization doze"),
        e(SettingsPage.STAY, "Samsung: Never sleeping apps", "one ui"),
        e(SettingsPage.STAY, "Notification permission", "foreground service"),
        e(SettingsPage.PINS, "Settings PIN", "password lock code"),
        e(SettingsPage.PINS, "Lighting PIN", "shabbos lights tile remove"),
        e(SettingsPage.PINS, "Pin display now", "lock task kiosk screen pinning"),
        e(SettingsPage.PINS, "Use other apps for 10 min", "leave kiosk"),
        e(SettingsPage.PINS, "Forgot the PIN", "reset adb"),
        e(SettingsPage.OWNER, "Device-owner kiosk", "dpm adb advanced"),
        e(SettingsPage.OWNER, "Re-pin automatically", "boot"),
        e(SettingsPage.OWNER, "Remove device owner"),

        // Device & maintenance
        e(SettingsPage.UPDATES, "Check now", "github release new version"),
        e(SettingsPage.UPDATES, "Download & install", "update apk"),
        e(SettingsPage.UPDATES, "Install updates automatically", "auto update"),
        e(SettingsPage.UPDATES, "GitHub repository", "owner name fork"),
        e(SettingsPage.UPDATES, "Access token", "private repository"),
        e(SettingsPage.UPDATES, "Allow CamDeck to install updates", "unknown apps permission"),
        e(SettingsPage.BACKUP, "Automatic backup", "daily download folder"),
        e(SettingsPage.BACKUP, "Restore a backup", "import file"),
        e(SettingsPage.BACKUP, "API key backup", "passphrase keys forget"),
        e(SettingsPage.BACKUP, "Export settings", "copy paste text"),
        e(SettingsPage.BACKUP, "Import settings", "paste"),
        e(SettingsPage.DIAGNOSTICS, "Event log", "share log clear boots crashes reconnects"),
        e(SettingsPage.DIAGNOSTICS, "More logging", "detailed debug log areas"),
        e(SettingsPage.DIAGNOSTICS, "More logging: UniFi detection strip", "events pictures"),
        e(SettingsPage.DIAGNOSTICS, "More logging: Zemer music", "song start slow"),
        e(SettingsPage.PAUSED, "CD ripper", "rip cds unfinished"),
        e(SettingsPage.ABOUT, "Version", "build number"),
        e(SettingsPage.ABOUT, "Send feedback", "email"),
        e(SettingsPage.ABOUT, "Built with", "credits licenses libraries"),
    )
}

/**
 * The search. Every word typed has to be found in an entry (so "hebrew photos" finds what has both); a word counts most when a word of the
 * entry's label starts with it, then when it is anywhere in the label, then in the extra words or the page's name. Results are the best
 * first and, among equals, in the order of the list (pages first). Pure: nothing here can fail.
 */
object SettingsSearch {
    /** The lower-case words of [text]: letters and digits, everything else is a break. */
    fun tokens(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** How well [e] matches [query] (the words typed), or null when one of them isn't in it. */
    fun score(e: SettingsEntry, query: List<String>): Int? {
        if (query.isEmpty()) return null
        val labelWords = tokens(e.label)
        val labelText = e.label.lowercase()
        val extra = e.words + " " + e.page.title + " " + e.page.group
        val extraWords = tokens(extra)
        val extraText = extra.lowercase()
        var total = 0
        for (t in query) {
            total += when {
                labelWords.any { it.startsWith(t) } -> 4
                labelText.contains(t) -> 3
                extraWords.any { it.startsWith(t) } -> 2
                extraText.contains(t) -> 1
                else -> return null
            }
        }
        return total
    }

    fun search(query: String, entries: List<SettingsEntry>, limit: Int = 14): List<SettingsEntry> {
        val q = tokens(query)
        if (q.isEmpty() || limit <= 0) return emptyList()
        val scored = ArrayList<Triple<Int, SettingsEntry, Int>>()
        for ((i, e) in entries.withIndex()) {
            val s = score(e, q) ?: continue
            scored += Triple(i, e, s)
        }
        return scored.sortedWith(compareByDescending<Triple<Int, SettingsEntry, Int>> { it.third }.thenBy { it.first }).map { it.second }.take(limit)
    }
}
