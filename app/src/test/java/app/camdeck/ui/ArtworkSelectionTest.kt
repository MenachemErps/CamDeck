package app.camdeck.ui

import app.camdeck.data.ArtworkOptions
import app.camdeck.info.HolidayItem
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ArtworkSelectionTest {
    private val friday = LocalDate.of(2026, 12, 25)
    private val saturday = friday.plusDays(1)
    private val reading = HolidayItem(saturday, "Parashat Vayechi", "parashat", false, "פָּרָשַׁת וַיְחִי")
    private fun choose(options: ArtworkOptions = ArtworkOptions(), day: LocalDate = friday,
        rolled: Boolean = false, month: Int = 3, date: Int = 15, chanukah: Int? = null,
        items: List<HolidayItem> = listOf(reading), family: List<String> = emptyList(),
        motzei: Boolean = false, mevorchim: Boolean = false, israel: Boolean = false) =
        ArtworkSelection.choose(options, day, rolled, month, date, israel, chanukah, items, family, motzei, mevorchim)

    @Test fun catalogueContainsAll110UniqueEntriesAndParshasResolve() {
        assertEquals(110, ArtworkCatalog.entries.size)
        assertEquals(110, ArtworkCatalog.byId.size)
        val portions = ArtworkCatalog.entries.filter { it.category in setOf("parsha", "combined_parsha") }
        assertEquals(61, portions.size)
        portions.forEach {
            assertEquals(it.id, ArtworkSelection.parsha(HolidayItem(saturday, "", "parashat", false, it.hebrew)))
        }
        assertEquals("acharei_mos_kedoshim", ArtworkSelection.parsha(HolidayItem(saturday,
            "Parashat Achrei Mot-Kedoshim", "parashat", false)))
    }

    @Test fun weeklyReadingChangesAfterRolloverAndDoesNotInventMissingData() {
        assertEquals(ArtworkChoice("vayechi", saturday), choose())
        assertEquals(ArtworkChoice("vayechi", saturday), choose(day = saturday))
        val next = HolidayItem(saturday.plusDays(7), "Parashat Shemot", "parashat", false)
        assertEquals(ArtworkChoice("shemos", next.date), choose(day = saturday, rolled = true, items = listOf(reading, next)))
        assertNull(choose(items = emptyList()))
        assertNull(choose(options = ArtworkOptions(enabled = false)))
        assertNull(choose(options = ArtworkOptions(parsha = false)))
    }

    @Test fun festivalWinsAndDiasporaDatesDiffer() {
        assertEquals("rosh_hashanah", choose(month = 0, date = 1, family = listOf("Wedding"),
            options = ArtworkOptions(family = true))?.id)
        assertEquals("shemini_atzeres", ArtworkSelection.festival(0, 22, false, false))
        assertEquals("simchas_torah", ArtworkSelection.festival(0, 22, true, false))
        assertEquals("shabbos_chol_hamoed_pesach", ArtworkSelection.festival(7, 18, false, true))
        assertNull(ArtworkSelection.festival(7, 22, true, false))
        assertNull(ArtworkSelection.festival(9, 7, true, false))
    }

    @Test fun chanukahCountsAndSpecialDates() {
        for (i in 1..8) assertEquals("chanukah_night_$i", choose(chanukah = i)?.id)
        assertEquals("vayechi", choose(chanukah = 9)?.id)
        assertEquals("rosh_chodesh", choose(date = 1)?.id)
        assertEquals("shabbos_mevorchim", choose(day = saturday, mevorchim = true)?.id)
        val special = HolidayItem(saturday, "Shabbat Zachor", "holiday", false)
        assertEquals("shabbos_zachor", choose(day = saturday, items = listOf(reading, special))?.id)
    }

    @Test fun personalCalendarArtworkIsOptInWithoutDisablingJewishDates() {
        val defaults = ArtworkOptions()
        assertFalse(defaults.family)
        assertTrue(defaults.holidays)
        assertTrue(defaults.special)
        val legacy = ArtworkOptions.fromJson(JSONObject().put("holidays", true).put("special", true))
        assertFalse(legacy.family)
        for (options in listOf(defaults, legacy)) {
            assertEquals("vayechi", choose(options = options, family = listOf("Birthday", "Wedding", "Bris"))?.id)
            assertEquals("rosh_hashanah", choose(options = options, month = 0, date = 1, family = listOf("Wedding"))?.id)
            assertEquals("chanukah_night_4", choose(options = options, chanukah = 4, family = listOf("Birthday"))?.id)
            assertEquals("rosh_chodesh", choose(options = options, date = 1, family = listOf("Anniversary"))?.id)
            assertNull(choose(options = options, items = emptyList(), family = listOf("Wedding")))
        }
        val optedIn = defaults.copy(family = true)
        assertEquals(optedIn, ArtworkOptions.fromJson(optedIn.toJson()))
        assertEquals("birthday", choose(options = optedIn, family = listOf("Birthday"))?.id)
    }

    @Test fun optionalCategoriesAndFamilyPriority() {
        assertEquals("vayechi", choose(family = listOf("Wedding"))?.id)
        assertEquals("anniversary", choose(options = ArtworkOptions(family = true),
            family = listOf("Wedding Anniversary"))?.id)
        assertEquals("erev_shabbos", choose(options = ArtworkOptions(shabbos = true))?.id)
        assertEquals("motzei_shabbos", choose(options = ArtworkOptions(shabbos = true),
            day = saturday, rolled = true, motzei = true)?.id)
        assertEquals("elul", choose(options = ArtworkOptions(seasons = true), month = 12)?.id)
    }
}
