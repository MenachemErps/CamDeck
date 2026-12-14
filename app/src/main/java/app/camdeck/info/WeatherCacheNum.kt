package app.camdeck.info

import org.json.JSONObject

/**
 * Temperatures in the saved forecast (review WX-1). No Android in here, so it is unit tested.
 *
 * JSON can't hold NaN, so a missing temperature used to be saved as 0. After a restart the saved forecast then said 0° for it
 * instead of letting the clean-up fill it from the hours, as it does for a fresh download. Now a missing temperature is saved as
 * null and read back as NaN. A forecast saved by an older version (with 0) reads exactly as before.
 */
object WeatherCacheNum {
    /** What to save for a temperature: the number, or JSON null when it is missing (NaN or infinite). */
    fun temp(v: Double): Any = if (v.isNaN() || v.isInfinite()) JSONObject.NULL else v

    /** A saved temperature: NaN when it was missing (null) or isn't there at all. */
    fun read(o: JSONObject, key: String): Double =
        if (!o.has(key) || o.isNull(key)) Double.NaN else o.optDouble(key, Double.NaN)
}
