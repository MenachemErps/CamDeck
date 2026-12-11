package app.camdeck.ui

import app.camdeck.info.HolidayItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ClockExtrasTest {
    private val day = LocalDate.of(2026, 12, 10)
    private val nb = ClockExtras.NBSP

    private fun item(title: String, he: String, category: String = "holiday", major: Boolean = false, on: LocalDate = day) =
        HolidayItem(on, title, category, major, he)

    /** 30 Kislev 5787, the day on the tablet's screenshot. */
    private val kislev30 = listOf(
        item("Chag HaBanot", "\u05D7\u05D2 \u05D4\u05D1\u05E0\u05D5\u05EA"),
        item("Rosh Chodesh Tevet", "\u05E8\u05D0\u05E9 \u05D7\u05D5\u05D3\u05E9 \u05D8\u05D1\u05EA", category = "roshchodesh"),
        item("Chanukah: 7 Candles", "\u05D7\u05E0\u05D5\u05DB\u05D4: \u05D6\u05F3 \u05E0\u05E8\u05D5\u05EA"),
        item("Parashat Miketz", "\u05E4\u05E8\u05E9\u05EA \u05DE\u05E7\u05E5", category = "parashat", on = day.plusDays(2)),
    )

    @Test fun theScreenshotDayReadsInOrderOfImportance() {
        val line = ClockExtras.build(kislev30, day, chanukah = "\u05D5\u05F3 \u05D3\u05D7\u05E0\u05D5\u05DB\u05D4", hebrew = true)
        assertEquals(
            listOf(
                "\u05D5\u05F3${nb}\u05D3\u05D7\u05E0\u05D5\u05DB\u05D4",
                "\u05E8\u05D0\u05E9${nb}\u05D7\u05D5\u05D3\u05E9${nb}\u05D8\u05D1\u05EA",
                "\u05D7\u05D2${nb}\u05D4\u05D1\u05E0\u05D5\u05EA",
                "\u05E4\u05E8\u05E9\u05EA${nb}\u05DE\u05E7\u05E5",
            ),
            line,
        )
    }

    @Test fun hebcalsCandleEntriesAreNotShown() {
        val line = ClockExtras.build(kislev30, day, chanukah = null, hebrew = false)
        assertTrue(line.none { it.contains("Candles") })
        assertEquals(listOf("Rosh${nb}Chodesh${nb}Tevet", "Chag${nb}HaBanot", "Parshas${nb}Miketz"), line)
    }

    @Test fun yomTovComesFirst() {
        val line = ClockExtras.build(listOf(item("Erev Pesach", ""), item("Pesach I", "", major = true)), day, null, hebrew = false)
        assertEquals(listOf("Pesach${nb}I", "Erev${nb}Pesach"), line)
    }

    @Test fun onlyThisWeeksParsha() {
        val far = item("Parashat Vayigash", "", category = "parashat", on = day.plusDays(7))
        assertTrue(ClockExtras.build(listOf(far), day, null, hebrew = false).isEmpty())
        val shabbos = item("Parashat Vayigash", "", category = "parashat", on = day)
        assertEquals(listOf("Parshas${nb}Vayigash"), ClockExtras.build(listOf(shabbos), day, null, hebrew = false))
    }

    @Test fun otherDaysAndOtherCategoriesAreLeftOut() {
        val list = listOf(item("Tzom Tevet", "", on = day.plusDays(1)), item("Candle lighting", "", category = "candles"))
        assertTrue(ClockExtras.build(list, day, null, hebrew = false).isEmpty())
    }

    @Test fun englishNamesAreUsedWhenHebcalHasNoHebrew() =
        assertEquals(listOf("Yom${nb}Kippur"), ClockExtras.build(listOf(item("Yom Kippur", "", major = true)), day, null, hebrew = true))

    @Test fun aVeryLongNameCanStillWrap() {
        val long = "Yom HaShoah VeHaGevurah Memorial Day"
        assertEquals(long, ClockExtras.keepTogether("  $long "))
    }

    @Test fun theSameTextOnlyOnce() =
        assertEquals(1, ClockExtras.build(listOf(item("Rosh Chodesh Tevet", "", category = "roshchodesh"), item("Rosh Chodesh Tevet", "")), day, null, false).size)

    @Test fun itemsAreTheSameLineAsBuildPlusWhatEachOneIs() {
        val heb = "\u05D5\u05F3 \u05D3\u05D7\u05E0\u05D5\u05DB\u05D4"
        val items = ClockExtras.buildItems(kislev30, day, chanukah = heb, chanukahDay = 6, hebrew = true)
        assertEquals(ClockExtras.build(kislev30, day, chanukah = heb, hebrew = true), items.map { it.text })
        assertEquals(
            listOf(ClockExtras.Kind.CHANUKAH, ClockExtras.Kind.ROSH_CHODESH, ClockExtras.Kind.OTHER, ClockExtras.Kind.PARSHA),
            items.map { it.kind },
        )
    }

    @Test fun onlyTheChanukahItemCarriesTheDay() {
        val items = ClockExtras.buildItems(kislev30, day, chanukah = "Chanukah day 6", chanukahDay = 6, hebrew = false)
        assertEquals(listOf<Int?>(6, null, null, null), items.map { it.chanukahDay })
        assertEquals("Chanukah${nb}day${nb}6", items.first().text)
    }

    @Test fun noChanukahMeansNoChanukahItem() {
        val items = ClockExtras.buildItems(kislev30, day, chanukah = null, chanukahDay = null, hebrew = false)
        assertTrue(items.none { it.kind == ClockExtras.Kind.CHANUKAH || it.chanukahDay != null })
    }

    @Test fun yomTovIsMajorAndComesBeforeEverything() {
        val items = ClockExtras.buildItems(listOf(item("Pesach I", "", major = true)), day, "Chanukah day 1", 1, hebrew = false)
        assertEquals(listOf(ClockExtras.Kind.MAJOR, ClockExtras.Kind.CHANUKAH), items.map { it.kind })
    }
}
