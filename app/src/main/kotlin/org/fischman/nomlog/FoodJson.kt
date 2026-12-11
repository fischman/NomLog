package org.fischman.nomlog

import org.json.JSONObject

/**
 * A food described as JSON: by an assistant (Claude) from photos of its package, or by Google's AI Mode from the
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

    /** The prompt sent along with the photos. */
    val prompt: String = listOf(
        "These photos show a packaged food: its name and its Nutrition Facts label. Read them and reply with one " +
            "JSON object in a code block, with exactly these keys:",
        """
        {
          "name": "the product's name without the brand, in normal capitalization",
          "brand": "the brand, or null",
          "serving": "the serving size as printed, e.g. \"2/3 cup (55g)\"",
          "serving_amount": the serving's weight in grams or volume in millilitres, as a number; null if not printed,
          "serving_unit": "g" or "ml", the unit of serving_amount,
          "calories": number,
          "carbs_g": number,
          "fat_g": number,
          "protein_g": number,
          "sodium_mg": number,
          "saturated_fat_g": number,
          "trans_fat_g": number,
          "polyunsaturated_fat_g": number,
          "monounsaturated_fat_g": number,
          "cholesterol_mg": number,
          "other": { nutrient key: number },
          "barcode": "the barcode's digits if a barcode is visible, else null"
        }
        """.trimIndent(),
        "All amounts are per serving, as printed on the label. Use null for a nutrient the label does not list, " +
            "and leave out a nutrient that the label gives only as a % Daily Value. Keys for \"other\", each amount " +
            "in the unit shown: " + Nutrient.entries.joinToString(", ") { "${it.key} (${it.unit})" } + ".",
        "If the photos are unclear, ask me rather than guessing.",
    ).joinToString("\n\n")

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
            other.keys().asSequence().mapNotNull { k -> Nutrient.byKey[k]?.let { n -> number(other, k)?.let { n to it } } }.toMap()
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
