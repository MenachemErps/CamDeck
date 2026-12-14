package app.camdeck.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val all = SettingsIndex.all

    // ---- the pages

    @Test
    fun everyPageHasAUniqueKeyAndTitle() {
        val pages = SettingsPage.entries
        assertEquals(pages.size, pages.map { it.key }.toSet().size)
        assertEquals(pages.size, pages.map { it.title }.toSet().size)
        assertTrue(pages.all { it.key.isNotBlank() && it.title.isNotBlank() && it.group.isNotBlank() })
    }

    @Test
    fun aSavedKeyFindsItsPageAndAnythingElseFindsNone() {
        for (p in SettingsPage.entries) assertEquals(p, SettingsPage.of(p.key))
        assertNull(SettingsPage.of(null))
        assertNull(SettingsPage.of(""))
        // A key from an older version of the app (when the pages were called sections).
        assertNull(SettingsPage.of("KIOSK"))
        assertNull(SettingsPage.of("nonsense"))
    }

    @Test
    fun theGroupsKeepTheOrderOfThePagesAndHoldEveryPageOnce() {
        val groups = SettingsPage.groups()
        assertEquals(SettingsPage.entries.map { it.group }.distinct(), groups.map { it.first })
        assertEquals(SettingsPage.entries.toList(), groups.flatMap { it.second })
    }

    @Test
    fun thePathSaysGroupThenPage() {
        assertEquals("Cameras \u2192 UniFi detections", SettingsPage.UNIFI.path)
        assertEquals("Always on \u2192 Pin & lock", SettingsPage.PINS.path)
        assertEquals("Cameras \u2192 Movement detection on this tablet", SettingsPage.MOTION.path)
    }

    @Test
    fun thePathsThatTheRestOfTheAppUsesStillExist() {
        // Texts elsewhere say "Settings \u2192 Cameras \u2192 UniFi detections" and so on: a group followed by a page with that name.
        fun has(group: String, title: String) = SettingsPage.entries.any { it.group == group && it.title == title }
        assertTrue(has("Cameras", "UniFi detections"))
        assertTrue(has("Cameras", "Movement detection on this tablet"))
        assertTrue(has("Cameras", "Small second camera"))
        assertTrue(has("Always on", "Pin & lock"))
        assertTrue(has("Calendar & events", "Invitation scanner"))
        // And the single pages that texts name on their own.
        val titles = SettingsPage.entries.map { it.title }
        for (t in listOf("Screen layout", "Colors", "Zmanim", "Weather", "Music", "Photos", "AI & API keys", "Updates", "Backup", "Diagnostics", "Widgets", "About")) {
            assertTrue(t, t in titles)
        }
    }

    // ---- the index

    @Test
    fun everyPageIsInTheIndexByItsOwnName() {
        for (p in SettingsPage.entries) assertTrue(p.key, all.any { it.page == p && it.label == p.title })
    }

    @Test
    fun noEntryIsListedTwiceForOnePageAndNoLabelIsBlank() {
        assertTrue(all.all { it.label.isNotBlank() })
        val pairs = all.map { it.page.key + "|" + it.label.lowercase() }
        assertEquals(pairs.size, pairs.toSet().size)
    }

    @Test
    fun everyPageHasSomethingBesidesItsNameToFind() {
        // A page with nothing but its name would be found only by the name. (Paused features and About are small on purpose.)
        for (p in SettingsPage.entries) assertTrue(p.key, all.count { it.page == p } >= 2)
    }

    // ---- searching

    @Test
    fun aBlankOrPunctuationOnlyQueryFindsNothing() {
        assertTrue(SettingsSearch.search("", all).isEmpty())
        assertTrue(SettingsSearch.search("   ", all).isEmpty())
        assertTrue(SettingsSearch.search("?! -", all).isEmpty())
    }

    @Test
    fun aPageIsFoundByItsNameAndComesFirst() {
        val r = SettingsSearch.search("unifi", all)
        assertEquals(SettingsPage.UNIFI, r.first().page)
        assertEquals(SettingsPage.UNIFI.title, r.first().label)
        // Capitals and punctuation don't matter.
        assertEquals(SettingsPage.UNIFI, SettingsSearch.search("  UniFi! ", all).first().page)
    }

    @Test
    fun aSettingIsFoundByItsLabelAndByTheExtraWordsOnItsEntry() {
        assertTrue(SettingsSearch.search("night brightness", all).any { it.page == SettingsPage.LAYOUT })
        assertTrue(SettingsSearch.search("rtsp", all).any { it.page == SettingsPage.CAMERAS })
        assertTrue(SettingsSearch.search("tapo", all).any { it.page == SettingsPage.STAY })
        assertTrue(SettingsSearch.search("fahrenheit", all).any { it.page == SettingsPage.WEATHER })
    }

    @Test
    fun theTownIsFoundOnTheWeatherPageAndOnTheLocationPage() {
        // The weather tile and the lighting screens say "Settings \u2192 Weather" for choosing the town, so it has to be there as well as on Location.
        val pages = SettingsSearch.search("town", all).map { it.page }.toSet()
        assertTrue(SettingsPage.WEATHER in pages)
        assertTrue(SettingsPage.LOCATION in pages)
    }

    @Test
    fun whatMovedIsFoundOnTheMovementPage() {
        val r = SettingsSearch.search("what moved", all)
        assertTrue(r.isNotEmpty())
        assertTrue(r.all { it.page == SettingsPage.MOTION })
        assertEquals("What moved", r.first().label)
    }

    @Test
    fun everyWordTypedHasToBeFound() {
        assertTrue(SettingsSearch.search("unifi banana", all).isEmpty())
        val both = SettingsSearch.search("hebrew photos", all)
        assertTrue(both.isNotEmpty())
        assertTrue(both.all { it.page == SettingsPage.PHOTOS })
    }

    @Test
    fun aWordThatStartsALabelWordBeatsOneFoundInTheMiddleOrInTheExtraWords() {
        val e1 = SettingsEntry(SettingsPage.CLOCK, "Hebrew date")
        val e2 = SettingsEntry(SettingsPage.CLOCK, "Unhebrewed")
        val e3 = SettingsEntry(SettingsPage.CLOCK, "Dates", "hebrew")
        val r = SettingsSearch.search("hebrew", listOf(e3, e2, e1))
        assertEquals(listOf(e1, e2, e3), r)
    }

    @Test
    fun equalScoresKeepTheOrderOfTheList() {
        val a = SettingsEntry(SettingsPage.CLOCK, "Alpha one")
        val b = SettingsEntry(SettingsPage.CLOCK, "Alpha two")
        assertEquals(listOf(a, b), SettingsSearch.search("alpha", listOf(a, b)))
        assertEquals(listOf(b, a), SettingsSearch.search("alpha", listOf(b, a)))
    }

    @Test
    fun hebrewFindsTheClockPageFirst() {
        val r = SettingsSearch.search("hebrew", all)
        assertEquals(SettingsPage.CLOCK, r.first().page)
        assertTrue(r.any { it.page == SettingsPage.MONTH })
    }

    @Test
    fun theNumberOfResultsIsLimited() {
        assertTrue(SettingsSearch.search("a", all, limit = 5).size <= 5)
        assertTrue(SettingsSearch.search("a", all, limit = 0).isEmpty())
        assertEquals(14, SettingsSearch.search("e", all).size)
    }

    @Test
    fun aSearchNeverReturnsAnEntryTwice() {
        val r = SettingsSearch.search("camera", all, limit = 100)
        assertEquals(r.size, r.toSet().size)
    }

    @Test
    fun scoreIsNullWhenAWordIsMissing() {
        val e = SettingsEntry(SettingsPage.ABOUT, "Version", "build")
        assertNotNull(SettingsSearch.score(e, listOf("version")))
        assertNull(SettingsSearch.score(e, listOf("version", "zzz")))
        assertNull(SettingsSearch.score(e, emptyList()))
    }

    @Test
    fun theWordsOfATextAreLettersAndDigits() {
        assertEquals(listOf("24", "hour", "time"), SettingsSearch.tokens("24-hour time"))
        assertEquals(listOf("shabbos", "yom", "tov"), SettingsSearch.tokens("Shabbos & Yom Tov"))
        assertTrue(SettingsSearch.tokens("").isEmpty())
        assertFalse(SettingsSearch.tokens("a b").isEmpty())
    }
}
