package org.fischman.m2fp

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToLong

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
) {
    operator fun plus(o: Nutrients) = Nutrients(kcal + o.kcal, carb + o.carb, fat + o.fat, protein + o.protein, sodium + o.sodium,
        satFat + o.satFat, transFat + o.transFat, polyFat + o.polyFat, monoFat + o.monoFat, cholesterol + o.cholesterol)
    operator fun times(f: Double) = Nutrients(kcal * f, carb * f, fat * f, protein * f, sodium * f,
        satFat * f, transFat * f, polyFat * f, monoFat * f, cholesterol * f)

    /** Whether any fat kind or cholesterol is given. */
    val hasFatDetail get() = satFat > 0 || transFat > 0 || polyFat > 0 || monoFat > 0 || cholesterol > 0
}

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
    /** True for a food-database row with no serving size: its "serving" is 100 g/ml. */
    val per100: Boolean = false,
) {
    /** Identity for de-duplicating copies of the same food. Fat kinds and cholesterol are not part of it (see UserDb.internFood). */
    val key: String
        get() = listOf(name, brand, servingDesc, per.kcal.roundToLong(), (per.carb * 10).roundToLong(),
            (per.fat * 10).roundToLong(), (per.protein * 10).roundToLong(), per.sodium.roundToLong()).joinToString("\u0001")
}

/** A diary line. [servings] is always in servings; [inUnits] records that the user typed g/ml instead. */
data class Entry(
    val id: Long = 0,
    val date: LocalDate,
    val meal: Int,
    val food: Food,
    val servings: Double,
    val inUnits: Boolean = false,
) {
    val nutrients get() = food.per * servings
    val quantityText: String
        get() = if (food.per100) "${fmt(servings * 100)} g/ml"
        else if (inUnits && food.servingAmount != null) "${fmt(servings * food.servingAmount)} ${food.servingUnit}"
        else "${fmt(servings)} × ${food.servingDesc}"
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
    /** Values from a later sync that differ from the user's edit, awaiting the user's choice: "name\u0001minutes\u0001kcal". */
    val pending: String? = null,
    /** The user confirmed this entry is not a duplicate. */
    val dupOk: Boolean = false,
)

data class Multiplier(val kind: String, val key: String, val factor: Double)

/** The multiplier for an exercise: a rule on its name wins over one on its source, which wins over one on its type. */
fun multiplierFor(e: Exercise, rules: List<Multiplier>): Double {
    for ((kind, value) in listOf("name" to e.name, "source" to e.source, "type" to e.type)) {
        rules.firstOrNull { it.kind == kind && it.key.equals(value, ignoreCase = true) }?.let { return it.factor }
    }
    return 1.0
}

/** Entries from different sources whose times overlap are likely the same activity recorded twice. */
fun likelyDuplicates(a: Exercise, b: Exercise): Boolean =
    a.id != b.id && !a.deleted && !b.deleted && !(a.dupOk && b.dupOk) && a.source != b.source &&
        a.startMs > 0 && b.startMs > 0 && a.startMs < b.endMs && b.startMs < a.endMs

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
        return Nutrients(budget, budget * carbPct / 100 / 4, budget * fatPct / 100 / 9, budget * proteinPct / 100 / 4, sodiumMg,
            satFat = budget * satFatPct / 100 / 9, cholesterol = cholesterolMg)
    }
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
    val sum = eleven.withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 3 else 1 }
    return eleven + ((10 - sum % 10) % 10)
}

/** A scanned or typed barcode as the number the food database keys on. UPC-E is expanded first. */
fun barcodeNumber(raw: String, upcE: Boolean = false): Long? {
    val digits = raw.filter { it.isDigit() }
    val full = if (upcE) expandUpcE(digits) ?: return null else digits
    return if (full.length in 7..14) full.toLongOrNull() else null
}

/** Search words: letters and digits only, lower-cased (so FTS operators such as OR cannot be typed). */
fun searchWords(query: String): List<String> =
    Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).map { it.value }.toList()

/** FTS4 query: every word must match; numbers match exactly, other words as prefixes. */
fun ftsQuery(query: String): String? =
    searchWords(query).takeIf { it.isNotEmpty() }?.joinToString(" ") { if (it.all(Char::isDigit)) it else "$it*" }

/** Number for display: no trailing ".0", at most one decimal. */
fun fmt(v: Double): String {
    val r = (v * 10).roundToLong() / 10.0
    return if (abs(r - r.roundToLong()) < 1e-9) r.roundToLong().toString() else r.toString()
}

fun fmt0(v: Double): String = v.roundToLong().toString()

fun String.toNumber(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
