package app.camdeck.info

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the Photo check keeps off the dashboard, from the labels ML Kit gives a picture ([PhotoGuard]). Pure (no Android besides org.json),
 * so it is unit tested. Every part is chosen in Settings \u2192 Photos \u2192 Photo check ([PhotoCheckPrefs]).
 *
 * 1. **Labels.** The bundled model's own labels for such pictures: Swimwear, Bathing, Bathroom, Wetsuit and Underwater (Google's
 *    published label list for the default model). Each has its own switch, all on by default. The names Swimming, Swimming pool, Pool,
 *    Bathtub and Shower, matched before, were not found in the part of that list that could be read; they are kept as other names of the
 *    switch they belong to ([Private.aliases]), which costs nothing if the model never gives them. A label is matched by its name (any
 *    case); its number in Google's list is used only when a label comes without a name.
 *    A label counts at or above the "How sure" level.
 *
 * 2. **Bare skin** (optional, off by default). The model has nothing for a bath close-up: a face in bubbles came back as Skin 95%, Smile,
 *    Fun, Mouth, Eyelash, Pattern, Flesh 48%, with no bath word at all. With this on, a picture is kept off when Skin or Flesh is at least
 *    [Config.skinPercent] and no clothing word ([CLOTHING]) is at least [Config.clothingPercent]. Some ordinary face close-ups have no
 *    clothing word either, so they are kept off too; that is the price, and why it is a choice.
 *
 * [Config.tag] names the rules (with [VERSION]); the remembered answers are kept only for the same rules, so changing a switch, or an app
 * update that changes the rules, checks every picture again once.
 */
object PhotoRules {
    /** Raise when the rules themselves change, so remembered answers are checked again once. */
    const val VERSION = 2

    /** One ML Kit label: its number in Google's list (-1 unknown), its name and how sure (0..1). */
    data class Label(val index: Int, val text: String, val confidence: Float)

    /** The model's labels for swimming and bath pictures, with their numbers in Google's published list for the default model. */
    enum class Private(val index: Int, val text: String, val aliases: Set<String> = emptySet()) {
        SWIMWEAR(68, "Swimwear", setOf("swimming", "swimming pool", "pool")),
        BATHING(201, "Bathing", setOf("bathtub", "shower")),
        BATHROOM(72, "Bathroom"),
        WETSUIT(34, "Wetsuit"),
        UNDERWATER(102, "Underwater"),
    }

    /** Words for bare skin. */
    val SKIN: Set<String> = setOf("skin", "flesh")

    /**
     * Clothing words: one of these, sure enough, means the person is dressed, so Bare skin doesn't keep the picture off. Shorts and Swimwear are
     * not here on purpose (swimming). Words the model doesn't have simply never match.
     */
    val CLOTHING: Set<String> = setOf(
        "shirt", "t-shirt", "sleeve", "dress", "jacket", "outerwear", "coat", "sweater", "hoodie", "jeans", "denim",
        "trousers", "pants", "suit", "tuxedo", "tie", "scarf", "hat", "cap", "beanie", "jersey", "uniform", "collar",
        "sari", "tights", "blazer",
    )

    const val MIN_SKIN = 60
    const val MAX_SKIN = 99
    const val DEFAULT_SKIN = 85
    const val MIN_CLOTHING = 30
    const val MAX_CLOTHING = 90
    const val DEFAULT_CLOTHING = 50

    /**
     * [off]: labels switched off (all on by default). [bareSkin]: the Bare skin rule. [skinPercent]: how sure Skin or Flesh must be.
     * [clothingPercent]: how sure a clothing word must be to count as dressed.
     */
    data class Config(
        val off: Set<Private> = emptySet(),
        val bareSkin: Boolean = false,
        val skinPercent: Int = DEFAULT_SKIN,
        val clothingPercent: Int = DEFAULT_CLOTHING,
    ) {
        /** Names these rules; no '|' in it (the photo list's signature uses that). */
        fun tag(): String {
            val on = Private.entries.filter { it !in off }.joinToString(",") { it.name.lowercase() }
            return "v" + VERSION + ";" + on + if (bareSkin) ";s" + skin() + "/" + clothing() else ""
        }

        fun skin(): Int = skinPercent.coerceIn(MIN_SKIN, MAX_SKIN)
        fun clothing(): Int = clothingPercent.coerceIn(MIN_CLOTHING, MAX_CLOTHING)

        fun toJson(): String {
            val a = JSONArray()
            off.forEach { a.put(it.name.lowercase()) }
            return JSONObject().put("off", a).put("bare", bareSkin).put("skin", skinPercent).put("cloth", clothingPercent).toString()
        }

        companion object {
            /** Never throws; anything unreadable is the default. Unknown label names are ignored; percentages are held to their ranges. */
            fun fromJson(text: String?): Config {
                if (text.isNullOrBlank()) return Config()
                return try {
                    val o = JSONObject(text)
                    val a = o.optJSONArray("off")
                    val off = HashSet<Private>()
                    if (a != null) for (i in 0 until a.length()) {
                        val n = a.optString(i)
                        Private.entries.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { off += it }
                    }
                    Config(
                        off = off,
                        bareSkin = o.optBoolean("bare", false),
                        skinPercent = o.optInt("skin", DEFAULT_SKIN).coerceIn(MIN_SKIN, MAX_SKIN),
                        clothingPercent = o.optInt("cloth", DEFAULT_CLOTHING).coerceIn(MIN_CLOTHING, MAX_CLOTHING),
                    )
                } catch (_: Exception) {
                    Config()
                }
            }
        }
    }

    private fun isPrivate(l: Label, p: Private): Boolean {
        if (l.text.isBlank()) return l.index == p.index
        val t = l.text.trim().lowercase()
        return t == p.text.lowercase() || t in p.aliases
    }

    /**
     * Why [labels] keep the picture off under [cfg], or empty when it may be shown. [minConfidence] (0..1) is the "How sure" level for the
     * labels of (1).
     */
    fun reasons(labels: List<Label>, minConfidence: Float, cfg: Config): List<String> {
        val out = ArrayList<String>()
        for (p in Private.entries) {
            if (p in cfg.off) continue
            val hit = labels.filter { it.confidence >= minConfidence && isPrivate(it, p) }.maxByOrNull { it.confidence } ?: continue
            out += p.text + " " + pct(hit.confidence)
        }
        if (cfg.bareSkin) {
            val skin = labels.filter { it.text.trim().lowercase() in SKIN }.maxByOrNull { it.confidence }
            val dressed = labels.any { it.text.trim().lowercase() in CLOTHING && it.confidence >= cfg.clothing() / 100f }
            if (skin != null && skin.confidence >= cfg.skin() / 100f && !dressed) {
                out += "Bare skin (" + skin.text.trim() + " " + pct(skin.confidence) + ", no clothing seen)"
            }
        }
        return out
    }

    private fun pct(c: Float): String = Math.round(c * 100).toString() + "%"
}
