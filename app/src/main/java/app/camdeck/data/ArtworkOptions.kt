package app.camdeck.data

import org.json.JSONObject

/** Optional clock decoration; saved with the ordinary settings and their backups. */
data class ArtworkOptions(
    val enabled: Boolean = true,
    val parsha: Boolean = true,
    val holidays: Boolean = true,
    val special: Boolean = true,
    val seasons: Boolean = false,
    val shabbos: Boolean = false,
    val family: Boolean = false,
    val size: Int = 100,
    val opacity: Int = 100,
    val adaptiveClock: Boolean = true,
    val occasionArtwork: Boolean = false
) {
    fun toJson() = JSONObject().put("enabled", enabled).put("parsha", parsha)
        .put("holidays", holidays).put("special", special).put("seasons", seasons)
        .put("shabbos", shabbos).put("family", family).put("size", size).put("opacity", opacity).put("adaptiveClock", adaptiveClock).put("occasionArtwork", occasionArtwork)

    companion object {
        fun fromJson(o: JSONObject?): ArtworkOptions {
            val d = ArtworkOptions()
            if (o == null) return d
            return ArtworkOptions(o.optBoolean("enabled", d.enabled), o.optBoolean("parsha", d.parsha),
                o.optBoolean("holidays", d.holidays), o.optBoolean("special", d.special),
                o.optBoolean("seasons", d.seasons), o.optBoolean("shabbos", d.shabbos),
                o.optBoolean("family", d.family), o.optInt("size", d.size).coerceIn(50, 100),
                o.optInt("opacity", d.opacity).coerceIn(30, 100), o.optBoolean("adaptiveClock", d.adaptiveClock),
                o.optBoolean("occasionArtwork", d.occasionArtwork))
        }
    }
}
