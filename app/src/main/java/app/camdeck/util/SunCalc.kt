package app.camdeck.util

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Sunrise, sunset and "sun N degrees below the horizon" times, calculated on the tablet with no
 * network. This is the standard sunrise/sunset algorithm from the US Naval Observatory's
 * "Almanac for Computers" (1990), good to about a minute at mid latitudes.
 *
 * Used as the last fallback when no zmanim source has today's times (internet down, cache from
 * another day), so the Hebrew date still rolls over at shkiah / tzeis, to give the National
 * Weather Service forecast a sunrise and sunset, and to tell day from night for its icons.
 *
 * Checked against published tables for New York City (Dec 7 2026): sunset 16:28:27 (tables: 4:28 PM),
 * sunrise 07:05:51 (7:06 AM), sun 8.5 degrees down 17:13:30 (OU "Tzeis 8.5": 5:13 PM).
 */
object SunCalc {
    /** Official sunrise / sunset: centre of the sun 50 arc-minutes below the horizon (refraction + radius). */
    const val SUNRISE_SUNSET = 90.833

    /** Tzeis as 3 small stars, sun 8.5 degrees below the horizon (what Hebcal calls tzeit85deg). */
    const val TZEIS_8_5 = 98.5

    /**
     * Local time on [date] when the sun's centre is at [zenith] degrees from straight up, rising in
     * the morning or setting in the evening. Null when it never gets there that day (polar regions).
     */
    fun time(
        date: LocalDate,
        lat: Double,
        lon: Double,
        zenith: Double,
        rising: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): LocalDateTime? {
        val n = date.dayOfYear
        val lngHour = lon / 15.0
        val t = n + ((if (rising) 6.0 else 18.0) - lngHour) / 24.0
        val m = 0.9856 * t - 3.289
        val l = norm360(m + 1.916 * sin(rad(m)) + 0.020 * sin(rad(2 * m)) + 282.634)
        var ra = norm360(deg(atan(0.91764 * tan(rad(l)))))
        ra = (ra + (floor(l / 90.0) * 90.0 - floor(ra / 90.0) * 90.0)) / 15.0
        val sinDec = 0.39782 * sin(rad(l))
        val cosDec = cos(asin(sinDec))
        val cosH = (cos(rad(zenith)) - sinDec * sin(rad(lat))) / (cosDec * cos(rad(lat)))
        if (cosH.isNaN() || cosH > 1.0 || cosH < -1.0) return null
        val h = (if (rising) 360.0 - deg(acos(cosH)) else deg(acos(cosH))) / 15.0
        val localMean = h + ra - 0.06571 * t - 6.622
        val ut = ((localMean - lngHour) % 24.0 + 24.0) % 24.0
        val utc = date.atStartOfDay(ZoneOffset.UTC).plusSeconds((ut * 3600.0).toLong())
        var local = utc.withZoneSameInstant(zone).toLocalDateTime()
        // UT can wrap into the neighbouring day; the event belongs to the date asked for.
        if (local.toLocalDate().isAfter(date)) local = local.minusDays(1)
        if (local.toLocalDate().isBefore(date)) local = local.plusDays(1)
        return local
    }

    fun sunrise(date: LocalDate, lat: Double, lon: Double): LocalDateTime? = time(date, lat, lon, SUNRISE_SUNSET, rising = true)

    fun sunset(date: LocalDate, lat: Double, lon: Double): LocalDateTime? = time(date, lat, lon, SUNRISE_SUNSET, rising = false)

    fun tzeis(date: LocalDate, lat: Double, lon: Double): LocalDateTime? = time(date, lat, lon, TZEIS_8_5, rising = false)

    /**
     * True between sunrise and sunset at [at] (tablet's time zone), false outside it. Null when there is no sunrise or sunset
     * around then (polar day or night), so the caller keeps whatever its source said.
     *
     * The daylight of one day can cross local midnight when the time zone is far from the place (a US evening on a tablet set
     * to UTC: sunset 00:31 the next day). [time] keeps every event on the date asked for, so such a sunset comes back as
     * 00:31 the same morning, before sunrise. Each day's sunset is therefore moved to after its sunrise, and the previous
     * day's daylight is checked too, since it may run past midnight into [at]'s date.
     */
    fun isDaylight(at: LocalDateTime, lat: Double, lon: Double): Boolean? {
        val today = daylightSpan(at.toLocalDate(), lat, lon)
        val yesterday = daylightSpan(at.toLocalDate().minusDays(1), lat, lon)
        if (today == null && yesterday == null) return null
        return listOfNotNull(today, yesterday).any { (rise, set) -> !at.isBefore(rise) && at.isBefore(set) }
    }

    /** Sunrise and the sunset after it for [date]'s daylight; null in polar day or night. */
    private fun daylightSpan(date: LocalDate, lat: Double, lon: Double): Pair<LocalDateTime, LocalDateTime>? {
        val rise = sunrise(date, lat, lon) ?: return null
        var set = sunset(date, lat, lon) ?: return null
        if (!set.isAfter(rise)) set = set.plusDays(1)
        return rise to set
    }

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun norm360(v: Double) = ((v % 360.0) + 360.0) % 360.0
}
