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
            options = ArtworkOptions(family = true, occasionArtwork = true))?.id)
        assertEquals("shemini_atzeres", ArtworkSelection.festival(0, 22, false, false))
        assertEquals("simchas_torah", ArtworkSelection.festival(0, 22, true, false))
        assertEquals("shabbos_chol_hamoed_pesach", ArtworkSelection.festival(7, 18, false, true))
        assertNull(ArtworkSelection.festival(7, 22, true, false))
        assertNull(ArtworkSelection.festival(9, 7, true, false))
    }

    @Test fun chanukahCountsAndSpecialDates() {
        val optedIn = ArtworkOptions(occasionArtwork = true)
        for (i in 1..8) assertEquals("chanukah_night_$i", choose(options = optedIn, chanukah = i)?.id)
        assertEquals("vayechi", choose(options = optedIn, chanukah = 9)?.id)
        assertEquals("rosh_chodesh", choose(options = optedIn, date = 1)?.id)
        assertEquals("shabbos_mevorchim", choose(options = optedIn, day = saturday, mevorchim = true)?.id)
        val special = HolidayItem(saturday, "Shabbat Zachor", "holiday", false)
        assertEquals("shabbos_zachor", choose(options = optedIn, day = saturday, items = listOf(reading, special))?.id)
    }

    @Test fun existingAndNewSettingsKeepWeeklyParshaUnlessExplicitlyOptedIn() {
        val legacy = JSONObject().put("holidays", true).put("special", true).put("family", true)
            .put("shabbos", true).put("seasons", true)
        val old = ArtworkOptions.fromJson(legacy)
        assertFalse(old.occasionArtwork)
        assertTrue(old.family)
        assertEquals("vayechi", choose(options = old, month = 0, date = 1, family = listOf("Wedding"))?.id)
        assertEquals("vayechi", choose(options = old, chanukah = 8)?.id)
        assertEquals("vayechi", choose(options = old, date = 1)?.id)
        assertEquals("vayechi", choose(options = old, month = 12)?.id)
        assertEquals("vayechi", choose(month = 0, date = 1)?.id)
        assertNull(choose(options = old, items = emptyList(), chanukah = 1))
        val enabled = old.copy(occasionArtwork = true)
        assertEquals(enabled, ArtworkOptions.fromJson(enabled.toJson()))
        assertEquals("rosh_hashanah", choose(options = enabled, month = 0, date = 1)?.id)
        assertEquals("vayechi", choose(options = enabled.copy(holidays = false, special = false,
            family = false, shabbos = false, seasons = false), chanukah = 1)?.id)
    }

    @Test fun optionalCategoriesAndFamilyPriority() {
        assertEquals("vayechi", choose(family = listOf("Wedding"))?.id)
        assertEquals("anniversary", choose(options = ArtworkOptions(family = true, occasionArtwork = true),
            family = listOf("Wedding Anniversary"))?.id)
        assertEquals("erev_shabbos", choose(options = ArtworkOptions(shabbos = true, occasionArtwork = true))?.id)
        assertEquals("motzei_shabbos", choose(options = ArtworkOptions(shabbos = true, occasionArtwork = true),
            day = saturday, rolled = true, motzei = true)?.id)
        assertEquals("elul", choose(options = ArtworkOptions(seasons = true, occasionArtwork = true), month = 12)?.id)
    }
}
