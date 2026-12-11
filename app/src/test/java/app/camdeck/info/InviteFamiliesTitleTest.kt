package app.camdeck.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteFamiliesTitleTest {
    private fun t(type: String?, fam: List<String?>, last: List<String?> = emptyList()) =
        InviteScanner.familiesTitle(type, fam, last)

    @Test fun weddingBothSides() = assertEquals("Wedding: Cohen - Levi", t("wedding", listOf("Cohen", "Levi")))

    @Test fun hebrewWedding() = assertEquals("חתונה: כהן - לוי", t("wedding", listOf("משפחת כהן", "לוי")))

    @Test fun sameNameBothSidesOnce() = assertEquals("Wedding: Cohen", t("wedding", listOf("Cohen", "cohen")))

    @Test fun stripsFamilyWords() = assertEquals("Wedding: Cohen - Levi", t("wedding", listOf("The Cohen Family", "Mr. & Mrs. Levi")))

    @Test fun fallsBackToHonoreeLastNames() = assertEquals("Engagement: Katz - Stern", t("engagement", emptyList(), listOf("Katz", null, "Stern")))

    @Test fun barMitzvahOneFamily() = assertEquals("Bar Mitzvah: Friedman", t("bar_mitzvah", listOf("Friedman")))

    @Test fun unknownTypeJustNames() = assertEquals("Cohen - Levi", t("party", listOf("Cohen", "Levi")))

    @Test fun noNamesIsNull() = assertNull(t("wedding", listOf(" ", null), listOf(null)))
}
