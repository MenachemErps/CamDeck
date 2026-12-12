package app.camdeck.info

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * The moon's phase, worked out on the tablet (no network): days since a known new moon
 * (6 Jan 2000, 18:14 UTC), divided by the mean length of a lunar month. This is the mean phase, so
 * it can be up to about half a day off the exact astronomical moment; plenty for a dashboard tile.
 */
object MoonPhase {
    data class Info(
        /** Days since the last new moon, 0 until about 29.5. */
        val age: Double,
        /** 0 = new, 0.5 = full, back to 1. */
        val fraction: Double,
        /** How much of the moon is lit, 0 to 100. */
        val illumination: Int,
        val name: String,
        val emoji: String,
        val waxing: Boolean,
    )

    const val SYNODIC_DAYS = 29.530588853
    /** 2000-01-06T18:14:00Z. */
    const val REFERENCE_NEW_MOON_MS = 947_182_440_000L

    private val NAMES = listOf(
        "New moon", "Waxing crescent", "First quarter", "Waxing gibbous",
        "Full moon", "Waning gibbous", "Last quarter", "Waning crescent",
    )
    private val EMOJI = listOf(
        "\uD83C\uDF11", "\uD83C\uDF12", "\uD83C\uDF13", "\uD83C\uDF14",
        "\uD83C\uDF15", "\uD83C\uDF16", "\uD83C\uDF17", "\uD83C\uDF18",
    )

    fun at(millis: Long): Info {
        val days = (millis - REFERENCE_NEW_MOON_MS) / 86_400_000.0
        var age = days % SYNODIC_DAYS
        if (age < 0) age += SYNODIC_DAYS
        val fraction = age / SYNODIC_DAYS
        val illumination = ((1 - cos(2 * PI * fraction)) / 2 * 100).roundToInt().coerceIn(0, 100)
        val index = ((fraction * 8) + 0.5).toInt() % 8
        return Info(age, fraction, illumination, NAMES[index], EMOJI[index], fraction < 0.5)
    }

    /** The phase on the evening of [date] (9 PM local), when people look at it. */
    fun on(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Info =
        at(date.atTime(21, 0).atZone(zone).toInstant().toEpochMilli())

    /** "Waxing gibbous \u00B7 82%". */
    fun label(i: Info): String = "${i.name} \u00B7 ${i.illumination}%"
}
