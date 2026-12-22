package app.camdeck.ui

import app.camdeck.data.ArtworkOptions
import app.camdeck.info.HolidayItem
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

internal data class ArtworkChoice(val id: String, val date: LocalDate)

/** Pure selection, based on the same Hebrew day and reading window as the clock. */
internal object ArtworkSelection {
    private fun key(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), "")

    private val parshas = ArtworkCatalog.entries.filter { it.category == "parsha" || it.category == "combined_parsha" }
    private val parshaNames = parshas.flatMap { e -> listOf(key(e.hebrew) to e.id, key(e.name) to e.id) }.toMap()
    private val aliases = mapOf(
        "bereshit" to "bereishis", "lechlecha" to "lech_lecha", "vayera" to "vayeira",
        "chayeisarah" to "chayei_sarah", "toldot" to "toldos", "vayetzei" to "vayeitzei",
        "vayishlach" to "vayishlach", "vayeshev" to "vayeshev", "miketz" to "miketz",
        "vayigash" to "vayigash", "vayechi" to "vayechi", "shemot" to "shemos",
        "vaera" to "vaeira", "bo" to "bo", "beshalach" to "beshalach", "yitro" to "yisro",
        "mishpatim" to "mishpatim", "terumah" to "terumah", "tetzaveh" to "tetzaveh",
        "kitisa" to "ki_sisa", "vayakhel" to "vayakhel", "pekudei" to "pekudei",
        "vayikra" to "vayikra", "tzav" to "tzav", "shmini" to "shemini",
        "tazria" to "tazria", "metzora" to "metzora", "achreimot" to "acharei_mos",
        "kedoshim" to "kedoshim", "emor" to "emor", "behar" to "behar",
        "bechukotai" to "bechukosai", "bamidbar" to "bamidbar", "nasso" to "nasso",
        "behaalotcha" to "behaaloscha", "shlach" to "shelach", "korach" to "korach",
        "chukat" to "chukas", "balak" to "balak", "pinchas" to "pinchas",
        "matot" to "matos", "masei" to "masei", "devarim" to "devarim",
        "vaetchanan" to "vaeschanan", "eikev" to "eikev", "reeh" to "reeh",
        "shoftim" to "shoftim", "kiteitzei" to "ki_seitzei", "kitavo" to "ki_savo",
        "nitzavim" to "nitzavim", "vayeilech" to "vayelech", "haazinu" to "haazinu",
        "vezothaberakhah" to "vezos_habracha", "vayakhelpekudei" to "vayakhel_pekudei",
        "tazriametzora" to "tazria_metzora", "achreimotkedoshim" to "acharei_mos_kedoshim",
        "beharbechukotai" to "behar_bechukosai", "chukatbalak" to "chukas_balak",
        "matotmasei" to "matos_masei", "nitzavimvayeilech" to "nitzavim_vayelech"
    )

    fun parsha(item: HolidayItem): String? =
        parshaNames[key(item.hebrew).removePrefix("פרשת")]
            ?: key(item.title).removePrefix("parashat").let { aliases[it] ?: parshaNames[it] }

    private val specialNames = ArtworkCatalog.entries.filter { it.category == "special_date" }
        .flatMap { listOf(key(it.name) to it.id, key(it.hebrew) to it.id) }.toMap() +
        mapOf("shabbatshekalim" to "shabbos_shekalim", "shabbatzachor" to "shabbos_zachor",
            "shabbatparah" to "shabbos_parah", "shabbathachodesh" to "shabbos_hachodesh",
            "shabbathagadol" to "shabbos_hagadol", "shabbatshuva" to "shabbos_shuva",
            "shabbatnachamu" to "shabbos_nachamu", "shabbatchazon" to "shabbos_chazon")

    // ICU HebrewCalendar month numbering. Shavuos/Pesach/Sukkos differ in Israel.
    fun festival(month: Int, day: Int, israel: Boolean, saturday: Boolean): String? = when {
        month == 0 && day in 1..2 -> "rosh_hashanah"
        month == 0 && day == 10 -> "yom_kippur"
        month == 0 && day in 15..21 -> if (day == 15 || (!israel && day == 16)) "sukkos" else "chol_hamoed_sukkos"
        month == 0 && day == 22 -> if (israel) "simchas_torah" else "shemini_atzeres"
        month == 0 && day == 23 && !israel -> "simchas_torah"
        month == 6 && day == 14 -> "purim"
        month == 7 && day in 15..(if (israel) 21 else 22) ->
            if (saturday && day in (if (israel) 16 else 17)..20) "shabbos_chol_hamoed_pesach" else "pesach"
        month == 8 && day == 18 -> "lag_baomer"
        month == 9 && day in 6..(if (israel) 6 else 7) -> "shavuos"
        else -> null
    }

    /**
     * Whether [hebrewDay] falls in the week leading up to Rosh Chodesh (other than Tishrei).
     * [upcoming] holds the (month, day) pairs (ICU numbering) of the next 7 Hebrew days (offsets 1..7).
     */
    fun isMevorchim(hebrewDay: Int, upcoming: List<Pair<Int, Int>>): Boolean =
        hebrewDay != 30 && upcoming.any { (m, d) -> d == 30 || (d == 1 && m != 0) }

    private fun stripMarks(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private fun isSelichos(item: HolidayItem): Boolean {
        val k = key(item.title)
        return k.contains("selichot") || k.contains("selichos")
    }

    fun choose(options: ArtworkOptions, civil: LocalDate, rolled: Boolean, month: Int, hebrewDay: Int,
        israel: Boolean, chanukah: Int?, items: List<HolidayItem>, familyTitles: List<String>,
        motzei: Boolean, mevorchim: Boolean): ArtworkChoice? {
        if (!options.enabled) return null
        val day = if (rolled) civil.plusDays(1) else civil
        val saturday = day.dayOfWeek == DayOfWeek.SATURDAY
        fun choice(id: String) = ArtworkChoice(id, day)
        val todays = items.filter { it.date == day }
        if (options.holidays) festival(month, hebrewDay, israel, saturday)?.let { return choice(it) }
        if (options.family) {
            val names = listOf(
                "yahrtzeit" to Regex("yahr?tzeit|yortzeit|(?<!\\p{L})יאה?רצא?ייט(?!\\p{L})", RegexOption.IGNORE_CASE),
                "bar_mitzvah" to Regex("\\bbar[ -]mitzvah\\b|(?<!\\p{L})בר[ -]מצוו?ה(?!\\p{L})", RegexOption.IGNORE_CASE),
                "birthday" to Regex("\\bbirthday\\b|(?<!\\p{L})יום הולדת(?!\\p{L})", RegexOption.IGNORE_CASE),
                "anniversary" to Regex("\\banniversary\\b|(?<!\\p{L})יום נישואי[ןם](?!\\p{L})", RegexOption.IGNORE_CASE),
                "wedding" to Regex("\\bwedding\\b|(?<!\\p{L})חתונה(?!\\p{L})", RegexOption.IGNORE_CASE),
                "bris" to Regex("\\b(bris|brit milah)\\b|(?<!\\p{L})ברית(?!\\p{L})", RegexOption.IGNORE_CASE))
            val cleaned = familyTitles.map(::stripMarks)
            names.firstOrNull { (_, pattern) -> cleaned.any { pattern.containsMatchIn(it) } }?.let { return choice(it.first) }
        }
        if (options.holidays && chanukah != null && chanukah in 1..8) return choice("chanukah_night_$chanukah")
        if (options.special) {
            todays.filter { it.category == "holiday" || it.category == "roshchodesh" }.firstNotNullOfOrNull {
                specialNames[key(it.hebrew)] ?: specialNames[key(it.title)]
            }?.let { return choice(it) }
            if (month == 4 && hebrewDay == 15) return choice("tu_bishvat")
            if (month == 5 && hebrewDay == 14) return choice("purim_katan")
            if (month == 8 && hebrewDay == 14) return choice("pesach_sheni")
            if (month == 11 && hebrewDay == 15) return choice("tu_bav")
            if (month == 11 && ((hebrewDay == 9 && !saturday) || (hebrewDay == 10 && day.dayOfWeek == DayOfWeek.SUNDAY))) return choice("tisha_bav")
            if (mevorchim && saturday) return choice("shabbos_mevorchim")
            if (hebrewDay == 30 || (hebrewDay == 1 && month != 0)) return choice("rosh_chodesh")
        }
        // Hebcal dates "Leil Selichot" on Saturday; after shkiah the Hebrew day rolls to Sunday, so match civil Saturday too.
        val selichosTonight = options.seasons && rolled && civil.dayOfWeek == DayOfWeek.SATURDAY &&
            items.any { it.date == civil && isSelichos(it) }
        if (selichosTonight) return ArtworkChoice("selichos", civil)
        if (options.shabbos) {
            if (motzei && civil.dayOfWeek == DayOfWeek.SATURDAY) return choice("motzei_shabbos")
            if (saturday) return choice("shabbos")
            if (day.dayOfWeek == DayOfWeek.FRIDAY) return choice("erev_shabbos")
        }
        if (options.seasons) {
            if (todays.any(::isSelichos)) return choice("selichos")
            if (month == 12) return choice("elul")
            if (month == 11 && hebrewDay in 1..9) return choice("nine_days")
            if (month == 10 && hebrewDay >= 17) return choice("three_weeks")
            if ((month == 7 && hebrewDay >= 16) || month == 8 || (month == 9 && hebrewDay <= 5)) return choice("sefiras_haomer")
        }
        if (options.parsha) {
            items.filter { it.category == "parashat" && !it.date.isBefore(day) && it.date.isBefore(day.plusDays(7)) }
                .minByOrNull { it.date }?.let { reading -> parsha(reading)?.let { return ArtworkChoice(it, reading.date) } }
        }
        return null
    }
}
