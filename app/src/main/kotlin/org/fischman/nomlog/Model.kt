package org.fischman.nomlog

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The nutrients carried besides calories, the macros, sodium, the fat kinds and cholesterol: whatever of these a
 * food's source lists. [key] is their name in the food database (fooddb/build.py, NUTRIENTS) and in stored
 * data; the order here is the display order.
 */
enum class Nutrient(val key: String, val label: String, val unit: String) {
    SUGARS("sugars", "Sugars", "g"),
    FIBER("fiber", "Fiber", "g"),
    IRON("iron", "Iron", "mg"),
    CALCIUM("calcium", "Calcium", "mg"),
    POTASSIUM("potassium", "Potassium", "mg"),
    ADDED_SUGARS("added_sugars", "Added sugars", "g"),
    VITAMIN_D("vitamin_d", "Vitamin D", "µg"),
    VITAMIN_C("vitamin_c", "Vitamin C", "mg"),
    VITAMIN_A("vitamin_a", "Vitamin A", "µg"),
    THIAMIN("thiamin", "Thiamin (B1)", "mg"),
    RIBOFLAVIN("riboflavin", "Riboflavin (B2)", "mg"),
    MAGNESIUM("magnesium", "Magnesium", "mg"),
    PHOSPHORUS("phosphorus", "Phosphorus", "mg"),
    ZINC("zinc", "Zinc", "mg"),
    NIACIN("niacin", "Niacin (B3)", "mg"),
    VITAMIN_B6("vitamin_b6", "Vitamin B6", "mg"),
    FOLATE("folate", "Folate", "µg"),
    VITAMIN_B12("vitamin_b12", "Vitamin B12", "µg"),
    COPPER("copper", "Copper", "mg"),
    SELENIUM("selenium", "Selenium", "µg"),
    VITAMIN_E("vitamin_e", "Vitamin E", "mg"),
    MANGANESE("manganese", "Manganese", "mg"),
    CHOLINE("choline", "Choline", "mg"),
    VITAMIN_K("vitamin_k", "Vitamin K", "µg"),
    CAFFEINE("caffeine", "Caffeine", "mg"),
    STARCH("starch", "Starch", "g"),
    PANTOTHENIC_ACID("pantothenic_acid", "Pantothenic acid", "mg"),
    WATER("water", "Water", "g"),
    SUGAR_ALCOHOLS("sugar_alcohols", "Sugar alcohols", "g"),
    IODINE("iodine", "Iodine", "µg"),
    SOLUBLE_FIBER("soluble_fiber", "Soluble fiber", "g"),
    INSOLUBLE_FIBER("insoluble_fiber", "Insoluble fiber", "g"),
    BIOTIN("biotin", "Biotin", "µg"),
    ;

    companion object {
        val byKey = entries.associateBy { it.key }
    }
}

/**
 * Calories and the tracked nutrients. Sodium and cholesterol are in mg, the rest in g. The fat kinds are parts of
 * [fat]; a food whose source does not give one has 0 there, so their totals can be undercounts.
 */
data class Nutrients(
    val kcal: Double = 0.0,
    val carb: Double = 0.0,
    val fat: Double = 0.0,
    val protein: Double = 0.0,
    val sodium: Double = 0.0,
    val satFat: Double = 0.0,
    val transFat: Double = 0.0,
    val polyFat: Double = 0.0,
    val monoFat: Double = 0.0,
    val cholesterol: Double = 0.0,
    /** The other nutrients the food's source lists, in each one's unit. One that is absent is not known. */
    val more: Map<Nutrient, Double> = emptyMap(),
) {
    operator fun plus(o: Nutrients) = Nutrients(
        kcal + o.kcal, carb + o.carb, fat + o.fat, protein + o.protein, sodium + o.sodium,
        satFat + o.satFat, transFat + o.transFat, polyFat + o.polyFat, monoFat + o.monoFat, cholesterol + o.cholesterol,
        if (o.more.isEmpty()) {
            more
        } else if (more.isEmpty()) {
            o.more
        } else {
            (more.keys + o.more.keys).associateWith {
                (more[it] ?: 0.0) +
                    (o.more[it] ?: 0.0)
            }
        },
    )
    operator fun times(f: Double) = Nutrients(
        kcal * f, carb * f, fat * f, protein * f, sodium * f,
        satFat * f, transFat * f, polyFat * f, monoFat * f, cholesterol * f, more.mapValues { it.value * f },
    )

    /** [more] as stored in the user database and in exports: "key=value;key=value". */
    val moreText get() = more.entries.sortedBy { it.key }.joinToString(";") { "${it.key.key}=${it.value}" }

    /** Whether any fat kind or cholesterol is given. */
    val hasFatDetail get() = satFat > 0 || transFat > 0 || polyFat > 0 || monoFat > 0 || cholesterol > 0
}

/** The [entries] that give some of the nutrient [of] picks, with how much each gives, most first. */
fun contributions(entries: List<Entry>, of: (Nutrients) -> Double): List<Pair<Entry, Double>> =
    entries.map { it to of(it.nutrients) }.filter { it.second > 0 }.sortedByDescending { it.second }

val MEALS = listOf("Breakfast", "Lunch", "Dinner", "Snacks")

/**
 * A food in the user database: a custom food, or a copy of a food-database row made when it was first logged, so
 * that diary history, recents and saved meals do not depend on the food database's contents or ids.
 * [per] is the nutrients of one serving. [servingAmount] is that serving's size in [servingUnit] ("g" or "ml"),
 * when known; quantities can then also be entered by weight/volume.
 */
data class Food(
    val id: Long = 0,
    val name: String,
    val brand: String = "",
    val servingDesc: String,
    val servingAmount: Double? = null,
    val servingUnit: String = "g",
    val per: Nutrients,
    val custom: Boolean = false,
    val barcode: Long? = null,
    /**
     * True for a food-database row with no serving size: its "serving" is 100 g or 100 ml ([servingUnit]), or
     * [PER_100_ANY] when the database does not say which.
     */
    val per100: Boolean = false,
    /** The food's id in the food database ([FoodDb]), for a food read from it in this run of the app; never stored. */
    val dbId: Long? = null,
    /** The size of a package of the food in [servingUnit], when the food database knows it (F28). */
    val packageAmount: Double? = null,
) {
    /** [servingDesc] as the app shows it: for a food of the food database, [databaseServingLabel]. */
    val servingLabel: String
        get() = if (custom) servingDesc else databaseServingLabel(servingDesc, servingAmount, servingUnit)

    /**
     * The units an amount of this food can be given in: servings, g or ml when the serving's size is known, and
     * the units the serving is described in ("1 1/2 cups (8 fl oz)" gives cups and fl oz). A serving whose weight is
     * known in g also takes oz, and one known only in oz also takes g; likewise ml and fl oz. A food without a serving size
     * takes its unit (and so oz or fl oz), or g/ml alone when its unit is not known.
     */
    val measures: List<Measure>
        get() {
            if (per100 && servingDesc == PER_100_ANY) return listOf(Measure(IN_WEIGHT, "g/ml", 100.0))
            val out = if (per100) mutableListOf() else mutableListOf(Measure(IN_SERVINGS, "servings", 1.0))
            if (servingAmount != null) out += Measure(IN_WEIGHT, servingUnit, servingAmount)
            val label = labelMeasures(servingDesc)
            // "1 cup" is left out: it is the same as a serving.
            for (m in label) {
                if (m.perServing != 1.0 && out.none { it.unit.equals(m.unit, ignoreCase = true) }) {
                    out += m
                }
            }
            // The other of g and oz, and of ml and fl oz, after the one known; none when the serving text states
            // both. An oz or fl oz in the serving text is used only when the serving's size is not known.
            for (c in CONVERSIONS) {
                val metric = (out + label).firstOrNull { unitKey(it.unit) in c.metric }
                val imperial = label.firstOrNull { unitKey(it.unit) in c.imperial }
                if (metric != null && imperial == null) {
                    out.add(out.indexOf(metric) + 1, Measure(c.code, c.unit, metric.perServing / c.factor))
                } else if (imperial != null && metric == null && servingAmount == null) {
                    val at = out.indexOf(imperial).let { if (it < 0) out.size else it + 1 }
                    out.add(at, Measure(IN_WEIGHT, c.metric.first(), imperial.perServing * c.factor))
                }
            }
            // A whole package, when it holds more than one serving (F28).
            if (packageAmount != null &&
                servingAmount != null &&
                packageAmount > servingAmount * 1.05 &&
                out.none { it.unit.equals("package", ignoreCase = true) }
            ) {
                out += Measure(IN_PACKAGE, "package", servingAmount / packageAmount)
            }
            return out
        }

    /** The measure with the given code, or this food's first when it has none such (its serving text has changed). */
    fun measure(code: Int): Measure = measures.firstOrNull { it.code == code } ?: measures.first()

    /** Identity for de-duplicating copies of the same food. Fat kinds and cholesterol are not part of it (see UserDb.internFood). */
    val key: String
        get() = listOf(
            name,
            brand,
            servingDesc,
            per.kcal.roundToLong(),
            (per.carb * 10).roundToLong(),
            (per.fat * 10).roundToLong(),
            (per.protein * 10).roundToLong(),
            per.sodium.roundToLong(),
        ).joinToString("\u0001")
}

/** The serving text of a food without a serving size whose values may be per 100 g or per 100 ml. */
const val PER_100_ANY = "100 g/ml"

/** An amount in a serving text: a number and a unit of weight or volume ("85 g", "2 oz", "8 fl oz", "1L"). */
private val SERVING_AMOUNT = Regex("""\d\s*(g|gr|grams?|mg|kg|ml|l|oz|fl\.?\s*oz|lbs?)\b""", RegexOption.IGNORE_CASE)

/**
 * A food-database serving text as shown (F27): in lower case when it is all capitals ("3 LINKS"), with USDA's ONZ
 * as oz, and with the serving's [amount] in [unit] after it when it names none: "1 POUCH" of 74 g shows as
 * "1 pouch (74 g)".
 */
fun databaseServingLabel(text: String, amount: Double?, unit: String): String {
    var t = text.trim()
    if (t == t.uppercase() && t.any { it.isLetter() }) t = t.lowercase()
    t = t.replace(Regex("(?<![A-Za-z])onz(?![A-Za-z])", RegexOption.IGNORE_CASE), "oz")
    return if (amount == null || SERVING_AMOUNT.containsMatchIn(t)) t else "$t (${fmt(amount)} $unit)"
}

/** A unit an amount of a food can be given in. [perServing] of it make one serving; [code] is what a diary line stores. */
data class Measure(val code: Int, val unit: String, val perServing: Double)

const val IN_SERVINGS = 0

/** In g or ml. */
const val IN_WEIGHT = 1

/** In oz, for a food whose serving's weight is known in g. */
const val IN_OZ = -1

/** In fl oz, for a food whose serving's volume is known in ml. */
const val IN_FL_OZ = -2

/** In packages, for a food whose package size is known ([Food.packageAmount]). */
const val IN_PACKAGE = -3

/** A metric unit and its US one: [factor] of the [metric] unit (its first spelling) make one [unit]. */
private class Conversion(val metric: List<String>, val imperial: Set<String>, val unit: String, val factor: Double, val code: Int)

private val CONVERSIONS = listOf(
    Conversion(listOf("g", "gr", "gram", "grams"), setOf("oz", "ounce", "ounces"), "oz", 28.349523125, IN_OZ),
    Conversion(
        listOf("ml", "milliliter", "milliliters", "millilitre", "millilitres"),
        setOf("fl oz", "floz", "fl ounce", "fl ounces", "fluid ounce", "fluid ounces"),
        "fl oz",
        29.5735295625,
        IN_FL_OZ,
    ),
)

/** A unit as written, for matching: lower case, without dots, single spaces ("Fl. Oz" is "fl oz"). */
private fun unitKey(unit: String) = unit.lowercase().replace(".", "").trim().replace(Regex("""\s+"""), " ")

private val MEASURE = Regex("""^\s*(?:(\d+)\s+(\d+)/(\d+)|(\d+)/(\d+)|(\d+(?:[.,]\d+)?|[.,]\d+))\s*(\p{L}[^|,;]*)""")

/**
 * The amounts a serving text states, each a number and a unit: its start, and each part in brackets.
 * "1 1/2 cups (8 fl oz)" gives 1.5 cups and 8 fl oz. Codes count the parts from 2, whether or not they parse.
 */
fun labelMeasures(desc: String): List<Measure> {
    val parts = listOf(desc.substringBefore('(')) + Regex("""\(([^)]*)\)""").findAll(desc).map { it.groupValues[1] }
    return parts.mapIndexedNotNull { i, part ->
        val g = MEASURE.find(part)?.groupValues ?: return@mapIndexedNotNull null
        val n = when {
            g[1].isNotEmpty() -> g[1].toDouble() + g[2].toDouble() / g[3].toDouble()
            g[4].isNotEmpty() -> g[4].toDouble() / g[5].toDouble()
            else -> g[6].replace(',', '.').toDouble()
        }
        val unit = g[7].trim().trimEnd('.')
        if (n > 0 && n.isFinite() && unit.isNotEmpty() && unit.length <= 24) Measure(2 + i, unit, n) else null
    }
}

/**
 * What "Quick Cal" logs: calories and nothing else. Its serving is described as 100 kcal so that an entry can be
 * given in kcal, and reads "Generic, N kcal".
 */
val GENERIC = Food(name = "Generic", servingDesc = "100 kcal", per = Nutrients(kcal = 100.0))

/** A diary line. [servings] is always in servings; [unit] is the code of the [Measure] the user typed the amount in. */
data class Entry(val id: Long = 0, val date: LocalDate, val meal: Int, val food: Food, val servings: Double, val unit: Int = IN_SERVINGS) {
    val nutrients get() = food.per * servings
    val quantityText: String
        get() = food.measure(unit).let {
            if (it.code == IN_SERVINGS) "${fmtQty(servings)} × ${food.servingLabel}" else "${fmtQty(servings * it.perServing)} ${it.unit}"
        }
}

/**
 * A recipe as a food: its ingredients' nutrients together, divided by the number of [servings] it makes. A serving's
 * weight is known when every ingredient's is, all in the same unit (g or ml): the recipe can then be logged by weight.
 */
fun recipeFood(base: Food, servings: Double, items: List<Entry>): Food {
    val total = items.fold(Nutrients()) { a, e -> a + e.nutrients }
    val units = items.map { it.food.servingUnit }.distinct()
    val weight = if (items.isNotEmpty() && units.size == 1 && items.all { it.food.servingAmount != null }) {
        items.sumOf { it.servings * it.food.servingAmount!! }
    } else {
        null
    }
    return base.copy(
        servingDesc = "1 serving",
        servingAmount = weight?.let { it / servings }?.takeIf { it > 0 },
        servingUnit = if (weight != null) units.single() else "g",
        per = total * (1 / servings),
        custom = true,
        per100 = false,
    )
}

const val CARDIO = 0
const val WEIGHTS = 1

data class Exercise(
    val id: Long = 0,
    val date: LocalDate,
    val category: Int = CARDIO,
    val name: String,
    val minutes: Double = 0.0,
    /** Calories as entered or as reported by Health Connect, before any multiplier. */
    val kcal: Double,
    /** "manual", or the package name of the app that wrote the Health Connect record. */
    val source: String = "manual",
    /** Health Connect exercise type name; empty for manual entries. */
    val type: String = "",
    val hcId: String? = null,
    val startMs: Long = 0,
    val endMs: Long = 0,
    /** The user changed a synced entry; sync must not silently overwrite it. */
    val edited: Boolean = false,
    /** Tombstone of a synced entry the user deleted, so sync does not bring it back. */
    val deleted: Boolean = false,
    /**
     * Values from a later sync that differ from the user's edit, awaiting the user's choice: "name\u0001minutes\u0001kcal".
     * Prefixed with [DECLINED] once the user chose to keep their own, so that the same values are not offered again.
     */
    val pending: String? = null,
    /** The user confirmed this entry is not a duplicate. */
    val dupOk: Boolean = false,
    /** For the daily steps entry ([STEPS_SOURCE]): the steps it counts. */
    val steps: Long = 0,
)

/** The source of the one entry per day made from Health Connect's steps (see HealthSync.syncSteps). */
const val STEPS_SOURCE = "steps"

/** Burned calories for a day's [steps]: those above [free] at [perThousand] kcal per 1000 steps. */
fun stepsKcal(steps: Long, perThousand: Double, free: Long): Double = maxOf(0L, steps - free) * perThousand / 1000

/**
 * Walking's energy cost above resting, about 0.5 kcal per kg per km: the horizontal term of the ACSM walking equation
 * (0.1 mL O2 per kg per m) at about 5 kcal per litre of O2. Returns kcal per 1000 steps.
 */
fun stepsKcalPerThousand(weightKg: Double, stepM: Double): Double = 0.5 * weightKg * stepM

/** The parts of [from]..[to] that none of [busy] covers, in order. */
fun gaps(from: Instant, to: Instant, busy: List<Pair<Instant, Instant>>): List<Pair<Instant, Instant>> {
    val out = mutableListOf<Pair<Instant, Instant>>()
    var at = from
    for ((s, e) in busy.sortedBy { it.first }) {
        if (s > at) out += at to minOf(s, to)
        if (e > at) at = e
        if (at >= to) break
    }
    if (at < to) out += at to to
    return out.filter { it.first < it.second }
}

data class Multiplier(val kind: String, val key: String, val factor: Double)

/** The multiplier for an exercise: a rule on its name wins over one on its source, which wins over one on its type. */
fun multiplierFor(e: Exercise, rules: List<Multiplier>): Double {
    for ((kind, value) in listOf("name" to e.name, "source" to e.source, "type" to e.type)) {
        rules.firstOrNull { it.kind == kind && it.key.equals(value, ignoreCase = true) }?.let { return it.factor }
    }
    return 1.0
}

const val DECLINED = "\u0002"

/** The synced values (name, minutes, kcal) the user has yet to choose about, if any. */
val Exercise.offered: List<String>?
    get() = pending?.takeUnless { it.startsWith(DECLINED) }?.split("\u0001")?.takeIf { it.size == 3 }

/** Entries from different sources whose times overlap are likely the same activity recorded twice. */
fun likelyDuplicates(a: Exercise, b: Exercise): Boolean = a.id != b.id &&
    !a.deleted &&
    !b.deleted &&
    !(a.dupOk && b.dupOk) &&
    a.source != b.source &&
    a.startMs > 0 &&
    b.startMs > 0 &&
    a.startMs < b.endMs &&
    b.startMs < a.endMs

data class Goal(
    val kcal: Double = 2000.0,
    val carbPct: Double = 50.0,
    val fatPct: Double = 30.0,
    val proteinPct: Double = 20.0,
    /** Dietary Guidelines for Americans 2020-2025: less than 2,300 mg/day. */
    val sodiumMg: Double = 2300.0,
    /** Saturated fat limit as a share of calories. Dietary Guidelines for Americans 2020-2025: less than 10%. */
    val satFatPct: Double = 10.0,
    /** The FDA Daily Value for cholesterol; the Dietary Guidelines give no number. */
    val cholesterolMg: Double = 300.0,
) {
    /** Calorie and macro targets for a day whose budget is the goal plus [exerciseKcal]. */
    fun targets(exerciseKcal: Double = 0.0): Nutrients {
        val budget = kcal + exerciseKcal
        return Nutrients(
            budget,
            budget * carbPct / 100 / 4,
            budget * fatPct / 100 / 9,
            budget * proteinPct / 100 / 4,
            sodiumMg,
            satFat = budget * satFatPct / 100 / 9,
            cholesterol = cholesterolMg,
        )
    }
}

/** Reads [Nutrients.moreText]; nutrients this version does not know are skipped. */
fun parseMore(text: String): Map<Nutrient, Double> = buildMap {
    for (part in text.split(';')) {
        val (k, v) = part.split('=').takeIf { it.size == 2 } ?: continue
        put(Nutrient.byKey[k] ?: continue, v.toDoubleOrNull() ?: continue)
    }
}

/**
 * A food-database row's nutrients (per 100 g/ml), unpacked: a varint whose bit i says nutrient i is given, then
 * for each given one, in that order, a varint of value * scale. [keys] and [scales] are the database's nutrients
 * table, by id. A nutrient among the ten fields that is not given reads as 0.
 */
fun unpackNutrients(blob: ByteArray, keys: List<String>, scales: IntArray): Nutrients {
    var at = 0
    fun varint(): Long {
        var v = 0L
        var shift = 0
        while (true) {
            val b = blob[at++].toInt()
            v = v or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return v
            shift += 7
        }
    }
    val mask = varint()
    val field = HashMap<String, Double>()
    val more = HashMap<Nutrient, Double>()
    for (i in keys.indices) {
        if (mask shr i and 1L == 0L) continue
        val v = varint().toDouble() / scales[i]
        val n = Nutrient.byKey[keys[i]]
        if (n != null) more[n] = v else field[keys[i]] = v
    }
    fun f(key: String) = field[key] ?: 0.0
    return Nutrients(
        f("kcal"), f("carb"), f("fat"), f("protein"), f("sodium"), f("sat_fat"), f("trans_fat"), f("poly_fat"),
        f("mono_fat"), f("cholesterol"), more,
    )
}

/** The 7-day week containing [d] that ends on [endDay]. */
fun weekOf(d: LocalDate, endDay: DayOfWeek): List<LocalDate> {
    val end = d.plusDays(((endDay.value - d.dayOfWeek.value + 7) % 7).toLong())
    return (6 downTo 0).map { end.minusDays(it.toLong()) }
}

/** Expands a UPC-E code (8 digits incl. number system and check digit, or the 6 middle digits) to 12-digit UPC-A. */
fun expandUpcE(code: String): String? {
    val d = when (code.length) {
        6 -> "0$code"
        7, 8 -> code.take(7)
        else -> return null
    }
    if (!d.all { it.isDigit() } || d[0] !in "01") return null
    val m = d.substring(1)
    val body = when (m[5]) {
        '0', '1', '2' -> "${m.substring(0, 2)}${m[5]}0000${m.substring(2, 5)}"
        '3' -> "${m.substring(0, 3)}00000${m.substring(3, 5)}"
        '4' -> "${m.substring(0, 4)}00000${m[4]}"
        else -> "${m.substring(0, 5)}0000${m[5]}"
    }
    val eleven = d[0] + body
    return eleven + gtinCheckDigit(eleven)
}

/** [barcode] as printed under the bars: at least 12 digits (a GTIN-8 or UPC-A as a GTIN-12), leading zeros kept. */
fun barcodeText(barcode: Long): String = barcode.toString().padStart(12, '0')

/** A scanned or typed barcode as the number the food database keys on. UPC-E is expanded first. */
fun barcodeNumber(raw: String, upcE: Boolean = false): Long? {
    val digits = raw.filter { it.isDigit() }
    val full = if (upcE) expandUpcE(digits) ?: return null else digits
    return if (full.length in 7..14) full.toLongOrNull() else null
}

/**
 * The numbers to look a scanned barcode up by, in order. An 8-digit code is ambiguous: the same bars can be an
 * EAN-8 or a UPC-E, and a scanner may report either, so a code read as EAN-8 is also tried as the UPC-A that it
 * expands to as UPC-E.
 */
fun barcodeNumbers(raw: String, upcE: Boolean = false): List<Long> {
    val digits = raw.filter { it.isDigit() }
    return listOfNotNull(barcodeNumber(raw, upcE), if (!upcE && digits.length == 8) barcodeNumber(raw, upcE = true) else null).distinct()
}

/**
 * The barcodes of the same store item as [barcode], if it is a store's label for a weighed item: a UPC-A starting
 * with 2, or an EAN-13 starting with 20 to 29 (GS1's in-store ranges). Its first digits (6 of a UPC-A, 7 of an
 * EAN-13) name the item; the rest (the price or weight, and check digits) change from package to package.
 * E.g. 269340110897 is item 69340 at $10.89.
 */
fun storeItemBarcodes(barcode: Long): LongRange? =
    if (barcode in 200_000_000_000L until 300_000_000_000L || barcode in 2_000_000_000_000L until 3_000_000_000_000L) {
        (barcode / 1_000_000 * 1_000_000).let { it until it + 1_000_000 }
    } else {
        null
    }

/** The GTIN check digit for [body], the digits before it. */
fun gtinCheckDigit(body: String): Char {
    val sum = body.reversed().withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 3 else 1 }
    return '0' + (10 - sum % 10) % 10
}

/**
 * The numbers to look up a scanned code by when it is not a product barcode itself, such as a store's markdown
 * sticker that embeds the product's UPC (without its check digit) and the price. They come from each run of 8 or
 * more of its digits: the run itself if its last digit is a valid check digit, and the run with a check digit added,
 * as numbers of up to 14 digits, longest first. Numbers [barcodeNumbers] gives are left out.
 */
fun embeddedBarcodes(raw: String): List<Long> {
    val digits = raw.filter { it.isDigit() }
    val out = LinkedHashSet<Long>()
    for (len in digits.length downTo 8) {
        for (start in 0..digits.length - len) {
            val run = digits.substring(start, start + len)
            if (len <= 14 && gtinCheckDigit(run.dropLast(1)) == run.last()) out += run.toLong()
            if (len <= 13) out += (run + gtinCheckDigit(run)).toLong()
        }
    }
    return (out - barcodeNumbers(raw).toSet()).toList()
}

private val DIGITAL_LINK = Regex("""^https?://[^/?#]+(?:/[^?#]*)?/01/(\d{8,14})(?:[/?#].*)?$""")

/** The GTIN in a GS1 Digital Link, e.g. https://id.gs1.org/01/00011110704566 (its /01/ path element); null for other text. */
fun digitalLinkGtin(raw: String): String? = DIGITAL_LINK.matchEntire(raw.trim())?.groupValues?.get(1)

/** The numbers to look a scanned code up by: [exact] first, then [embedded] (embeddedBarcodes) if none of those is found. */
data class ScanLookup(val exact: List<Long>, val embedded: List<Long>)

/**
 * What to look a scanned code up by. A GS1 Digital Link gives its GTIN. Other text from a 2D code (QR, Data Matrix,
 * PDF417, Aztec) is a barcode only if it is all digits, and is not searched for an embedded one: web addresses carry
 * runs of digits that are not barcodes. A linear code ([linear]) is also searched, for stores' markdown stickers.
 */
fun scanLookup(raw: String, linear: Boolean, upcE: Boolean = false): ScanLookup {
    digitalLinkGtin(raw)?.let { return ScanLookup(barcodeNumbers(it), emptyList()) }
    if (!linear) return ScanLookup(if (raw.all { it.isDigit() }) barcodeNumbers(raw) else emptyList(), emptyList())
    return ScanLookup(barcodeNumbers(raw, upcE), embeddedBarcodes(raw))
}

/** The numbers to look up a barcode typed in the search box by: a search of only digits, 8 to 14 of them, is a barcode. */
fun typedBarcode(query: String): List<Long> {
    val q = query.trim()
    return if (q.length in 8..14 && q.all { it in '0'..'9' }) barcodeNumbers(q) else emptyList()
}

private val SMALL_WORDS = setOf("a", "an", "and", "for", "in", "of", "or", "the", "to", "with")

/** Abbreviations that stay in capitals in a name. Chosen with the user from those the food database's mixed-case names keep in capitals. */
private val CAPITALS = setOf(
    "BBQ", "PB", "BLT", "IPA", "EVOO", "TVP", "MSG", "ACV",
    "IQF", "GF", "USDA", "MRE", "PDO", "DOP", "AOP", "GMO", "IGP", "UHT", "RTD",
    "CBD", "MCT", "BCAA", "DHA", "MGO", "EAA", "THC", "UMF", "CLA", "HMB",
    "USA", "KC", "NY", "NZ", "NYC", "UK", "XL", "XXL", "II", "III", "IV",
    "CVS", "HEB", "IHOP", "GNC", "PB2", "AG1", "LMNT", "TGI", "KFC",
    // Food-service codes.
    "CN", "WG", "PF", "IW", "FC", "SS",
)

/** Units, lower-case after a number ("12 oz", "8 fl oz"). */
private val UNITS = setOf("oz", "fl", "lb", "lbs", "ct", "ml", "g", "kg", "mg", "pk", "pc", "pcs", "qt", "pt", "gal")

/**
 * A food or brand name that came in capitals throughout (as most of USDA's do), in title case: "TUNA SALAD, TUNA"
 * becomes "Tuna Salad, Tuna". Small words and units after a number are lower-case, and some abbreviations keep
 * their capitals: "BBQ'S 12 OZ" becomes "BBQ's 12 oz". Names with any lower-case letter are left as they are.
 */
fun properCase(s: String): String {
    if (s.none { it.isLetter() } || s.any { it.isLowerCase() }) return s
    val out = StringBuilder(s.length)
    // A word is a run of letters, digits and apostrophes ("JOE'S", "12OZ"); its first character is capitalised.
    var start = 0
    // Whether a number, or a number and units, came just before, with only spaces or a hyphen since.
    var afterNumber = false
    while (start < s.length) {
        var end = start
        while (end < s.length && (s[end].isLetterOrDigit() || s[end] == '\'' || s[end] == '’')) end++
        if (end == start) {
            if (s[start] != ' ' && s[start] != '-') afterNumber = false
            out.append(s[start])
            start++
            continue
        }
        val upper = s.substring(start, end)
        val word = upper.lowercase()
        val stem = upper.takeWhile { it != '\'' && it != '’' }
        val unit = afterNumber && word in UNITS
        out.append(
            when {
                stem in CAPITALS -> stem + word.substring(stem.length)
                unit -> word
                start > 0 && word in SMALL_WORDS -> word
                else -> word.replaceFirstChar { it.uppercase() }
            },
        )
        afterNumber = unit || upper.all { it.isDigit() }
        start = end
    }
    return out.toString()
}

/** Search words: letters and digits only, lower-cased (so FTS operators such as OR cannot be typed). */
fun searchWords(query: String): List<String> = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).map { it.value }.toList()

/**
 * A row of the food search's list, for its order ([searchOrder]): a saved meal, one of the user's foods, or a food
 * database match ([dbOrder]: its place among them).
 */
data class SearchItem<T>(
    val value: T,
    val id: String,
    val name: String,
    val brand: String = "",
    /** Ranked as a food without a serving size (F14). */
    val per100: Boolean = false,
    /** When it was last logged, ms since the epoch; 0 for never. */
    val lastUsed: Long = 0,
    val dbOrder: Int = 0,
)

/** A food's [SearchItem.per100]: no serving size, or a serving of just 100 g or 100 ml (F14). */
fun rankedPer100(f: Food) = f.per100 || Regex("100 ?(g|ml)", RegexOption.IGNORE_CASE).matches(f.servingDesc.trim())

/**
 * The order of the food search's rows (F10, F11). Before anything is typed: what was logged, most recently first,
 * and nothing else. With a search: what was logged, most recently first; then the rest, every type of row alike, as
 * the food database ranks its own: a serving size first (F14), then shorter name plus brand, then name; then the
 * database's order.
 */
fun <T> searchOrder(items: List<SearchItem<T>>, typed: Boolean): List<SearchItem<T>> {
    val (used, unused) = items.partition { it.lastUsed > 0 }
    val recent = used.sortedByDescending { it.lastUsed }
    return if (!typed) {
        recent
    } else {
        recent + unused.sortedWith(
            compareBy<SearchItem<T>>({ it.per100 }, { it.name.length + it.brand.length }, { it.name.lowercase() })
                .thenBy { it.dbOrder },
        )
    }
}

/**
 * How the food database's search index holds the words of a serving (F9; serving_search and serving_units there,
 * from fooddb/build.py): each after [mark], a character [searchWords] never keeps, so that no typed word matches
 * serving words as a prefix; only words of [minLength] or more characters; and none of [units] (cup, tbsp, can, ...).
 */
data class ServingSearch(val mark: String, val minLength: Int, val units: Set<String>) {
    /**
     * Whether a search word may match a word of a food's serving: [minLength] or more characters, not all digits, not
     * one of [units]. The index holds only such serving words (serving_words in fooddb/build.py). Shorter words
     * would match units ("g", "oz") and make the database's query slower.
     */
    fun matches(w: String) = w.length >= minLength && !w.all(Char::isDigit) && w !in units
}

/**
 * FTS5 query for the food database (F9): every word must match a word of the name or brand as a prefix, or the
 * calories exactly if it is a number, or else ([ServingSearch.matches]) a word of the serving exactly; and at least one word
 * must match the name, brand or calories. That holds by itself when some word cannot match the serving, which keeps
 * such queries as fast as before.
 */
fun ftsQuery(query: String, serving: ServingSearch): String? {
    val words = searchWords(query).ifEmpty { return null }
    fun named(w: String) = if (w.all(Char::isDigit)) w else "$w*"
    if (words.size == 1) return named(words[0])
    val any = if (words.all(serving::matches)) words.joinToString(" OR ", "(", ") AND ") { named(it) } else ""
    return any + words.joinToString(" AND ") { if (serving.matches(it)) "(${named(it)} OR ${serving.mark}$it)" else named(it) }
}

/**
 * Whether one of the user's foods matches the search [words] (F9): each word is in [named] (its name, brand and
 * calories, lower-cased) or ([ServingSearch.matches]) is a word of [servingDesc]; and at least one word is in
 * [named].
 */
fun userFoodMatches(words: List<String>, named: String, servingDesc: String, serving: ServingSearch): Boolean {
    val servingWords by lazy { searchWords(servingDesc).toSet() }
    return words.any { it in named } && words.all { it in named || (serving.matches(it) && it in servingWords) }
}

/** Number for display: no trailing ".0", at most one decimal. */
fun fmt(v: Double): String {
    val r = (v * 10).roundToLong() / 10.0
    return if (abs(r - r.roundToLong()) < 1e-9) r.roundToLong().toString() else r.toString()
}

/** An amount of food for display: up to three decimals ("0.85", "113.398", "2"). */
fun fmtQty(v: Double): String =
    if (!v.isFinite()) "0" else java.math.BigDecimal(v).setScale(3, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

fun fmt0(v: Double): String = v.roundToLong().toString()

/** Number for display that keeps small amounts (0.58 µg) readable: two decimals under 10, else as [fmt]. */
fun fmtSmall(v: Double): String = if (abs(v) >=
    10
) {
    fmt(v)
} else {
    ((v * 100).roundToLong() / 100.0).let {
        if (it == it.roundToLong().toDouble()) {
            it.roundToLong().toString()
        } else {
            it.toString()
        }
    }
}

fun String.toNumber(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
