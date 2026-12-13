package org.fischman.nomlog

import android.content.Context
import kotlin.math.ln
import kotlin.math.roundToLong

/** An activity of the 2024 Adult Compendium of Physical Activities, with its MET value (see exercisedb/build.py). */
data class Activity(val code: String, val met: Double, val heading: String, val description: String)

/**
 * Calories an activity of [met] METs burns per minute for someone of [weightKg], above resting: 1 MET is about
 * 1 kcal per kg per hour, and the resting 1 MET is left out, because the day's calorie goal already counts it (as
 * steps leave it out, X21). Never below 0.
 */
fun activityKcalPerMinute(met: Double, weightKg: Double): Double = maxOf(0.0, met - 1) * weightKg / 60

/** The Compendium's activities, from the app's assets (compendium.tsv), and the search over them. */
object Compendium {
    const val FILE = "compendium.tsv"

    /** The rows of [tsv]: a header line, then code, MET, heading and description, tab-separated. */
    fun parse(tsv: String): List<Activity> = tsv.lineSequence().drop(1).filter { it.isNotBlank() }.map { line ->
        val (code, met, heading, description) = line.split('\t')
        Activity(code, met.toDouble(), heading, description)
    }.toList()

    @Volatile
    private var loaded: List<Activity>? = null

    fun all(context: Context): List<Activity> =
        loaded ?: context.assets.open(FILE).use { parse(it.readBytes().decodeToString()) }.also { loaded = it }

    /** The words of [text], lower case: runs of letters, and numbers with their decimals ("2.6" is one word). */
    fun words(text: String): List<String> = Regex("[\\p{L}]+|\\d+(?:\\.\\d+)?").findAll(text.lowercase()).map { it.value }.toList()

    /**
     * Whether query word [q] matches word [w]: a number or a word of 1 or 2 letters as the start of it ("6" finds
     * "6.7" but not "2.6"), a longer word anywhere in it ("cycling" finds "bicycling").
     */
    private fun matches(q: String, w: String) = if (q[0].isDigit() || q.length < 3) w.startsWith(q) else w.contains(q)

    /**
     * The activities matching any word of [query] in their description or heading, best first: by the sum over the
     * query words they match of how rare each is among the activities (so "volleyball" counts for more than "6"), then
     * those whose description starts with a query word, then the Compendium's order (by code, which keeps an
     * activity's variants together, e.g. running by speed). Not every word has to match: "fencing practice" finds
     * fencing.
     */
    fun search(activities: List<Activity>, query: String, limit: Int = 50): List<Activity> {
        val qs = words(query)
        if (qs.isEmpty()) return emptyList()
        val own = activities.map { words(it.description + " " + it.heading) }
        val hits = own.map { ws -> qs.map { q -> ws.any { matches(q, it) } } }
        val rarity = qs.indices.map { i -> ln(activities.size.toDouble() / maxOf(1, hits.count { it[i] })) }
        return activities.indices.filter { a -> hits[a].any { it } }
            .sortedWith(
                // Rounded, so rows matching equally rare words tie whatever order their rarities were added in.
                compareByDescending<Int> { a -> (qs.indices.sumOf { if (hits[a][it]) rarity[it] else 0.0 } * 1e6).roundToLong() }
                    .thenByDescending { a -> own[a].firstOrNull()?.let { w -> qs.any { matches(it, w) } } == true }
                    .thenBy { activities[it].code },
            )
            .take(limit).map { activities[it] }
    }
}
