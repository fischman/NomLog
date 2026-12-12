package org.fischman.nomlog

import org.json.JSONObject

/**
 * A food described as JSON: by Google Lens from photos of its package, or by Google's AI Mode from the
 * web. The prompt and the search that ask for it, and the parser for the answer. Values are per serving, as on a
 * Nutrition Facts label.
 */
object FoodJson {
    /**
     * A query asking for [food]'s nutrition as this JSON, for a food not in the database (a restaurant dish, say), for
     * Google. Key names are in backquotes, meant to keep Google from rewriting their underscores as spaces.
     */
    fun webSearchQuery(food: String): String =
        "nutrition facts for ${food.trim()} from one source such as MyNetDiary, as one JSON object with keys `name`, " +
            "`brand`, `serving`, `serving_amount`, `serving_unit` (g or ml), `calories`, `carbs_g`, `fat_g`, `protein_g`, " +
            "`sodium_mg`, `saturated_fat_g`, `trans_fat_g`, `polyunsaturated_fat_g`, `monounsaturated_fat_g`, " +
            "`cholesterol_mg`, `source_url`"

    /** [webSearchQuery] as a Google search URL; udm=50 opens it in AI Mode. */
    fun webSearchUrl(food: String): String =
        "https://www.google.com/search?udm=50&q=" + java.net.URLEncoder.encode(webSearchQuery(food), "UTF-8")

    /**
     * What to ask Google Lens about the photos (see LabelPhotos): a search query, short and without backticks. On
     * the emulator (2026-12-12) Lens gave no answer to longer requests, such as the one written for Claude before.
     */
    const val PHOTO_QUERY = "nutrition facts from this label as one JSON object with keys name, brand, serving, serving_amount, " +
        "serving_unit, calories, carbs_g, fat_g, protein_g, sodium_mg, saturated_fat_g, trans_fat_g, polyunsaturated_fat_g, " +
        "monounsaturated_fat_g, cholesterol_mg, other (an object of the other nutrients listed, such as sugars, added_sugars, " +
        "fiber, potassium), barcode"

    /** What the JSON gives, for the food form. */
    data class Parsed(
        val name: String,
        val brand: String,
        val serving: String,
        val servingAmount: Double?,
        val servingUnit: String,
        val per: Nutrients,
        val barcode: Long?,
    )

    /** [o] with its keys, and those of objects in it, in lower case with spaces and hyphens as underscores. */
    private fun normalized(o: JSONObject): JSONObject = JSONObject().also { out ->
        for (k in o.keys()) {
            val v = o.get(k)
            out.put(k.trim().lowercase().replace(Regex("[\\s-]+"), "_"), if (v is JSONObject) normalized(v) else v)
        }
    }

    /** Micrograms in a unit that "other" keys may end in. */
    private val MICROGRAMS = mapOf("g" to 1e6, "mg" to 1e3, "mcg" to 1.0, "ug" to 1.0, "µg" to 1.0, "μg" to 1.0)

    /**
     * The nutrient an "other" key names, and the factor from the key's unit to the nutrient's: Google gives keys
     * with units, such as "fiber_g" and "iron_mg". Null for a key that names none, or a unit that is not a weight.
     */
    private fun otherNutrient(key: String): Pair<Nutrient, Double>? {
        Nutrient.byKey[key]?.let { return it to 1.0 }
        val unit = key.substringAfterLast('_')
        val n = Nutrient.byKey[key.substringBeforeLast('_')] ?: return null
        val from = MICROGRAMS[unit] ?: return null
        return n to from / MICROGRAMS.getValue(n.unit)
    }

    /**
     * Parses an answer: the JSON object, possibly with text or a code fence around it. Keys match ignoring case, and
     * spaces or hyphens for underscores (Google's answers give "cholesterol mg"). Throws IllegalArgumentException,
     * with a message for the user, if it is not usable.
     */
    fun parse(text: String): Parsed {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start) { "No JSON object found" }
        val o = try {
            normalized(JSONObject(text.substring(start, end + 1)))
        } catch (e: org.json.JSONException) {
            throw IllegalArgumentException("Not valid JSON: ${e.message}")
        }
        fun string(key: String) = if (o.isNull(key)) "" else o.optString(key).trim()
        fun number(obj: JSONObject, key: String): Double? = when (val v = if (obj.isNull(key)) null else obj.opt(key)) {
            is Number -> v.toDouble()
            is String -> v.filter { it.isDigit() || it == '.' || it == ',' }.toNumber()
            else -> null
        }?.takeIf { it >= 0 }
        fun number(key: String) = number(o, key) ?: 0.0

        val name = string("name")
        require(name.isNotEmpty()) { "No \"name\"" }
        val kcal = number(o, "calories") ?: throw IllegalArgumentException("No \"calories\"")
        val more = o.optJSONObject("other")?.let { other ->
            other.keys().asSequence().mapNotNull { k ->
                otherNutrient(k)?.let { (n, factor) -> number(other, k)?.let { n to it * factor } }
            }.toMap()
        } ?: emptyMap()
        return Parsed(
            name = name,
            brand = string("brand"),
            serving = string("serving").ifEmpty { "1 serving" },
            servingAmount = number(o, "serving_amount")?.takeIf { it > 0 },
            servingUnit = if (string("serving_unit").lowercase() == "ml") "ml" else "g",
            per = Nutrients(
                kcal, number("carbs_g"), number("fat_g"), number("protein_g"), number("sodium_mg"),
                number("saturated_fat_g"), number("trans_fat_g"), number("polyunsaturated_fat_g"),
                number("monounsaturated_fat_g"), number("cholesterol_mg"), more,
            ),
            barcode = barcodeNumber(string("barcode")),
        )
    }
}
