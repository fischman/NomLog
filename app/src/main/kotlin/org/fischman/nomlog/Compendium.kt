package org.fischman.nomlog

import android.content.Context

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

    /**
     * The activities whose description or heading holds every word of [query] ([searchWords]) anywhere, as saved
     * meals, recipes and the user's own foods are matched (UserDb.searchFoods), in the Compendium's order: by code, which keeps an activity's variants together,
     * e.g. running by speed.
     */
    fun search(activities: List<Activity>, query: String, limit: Int = 50): List<Activity> {
        val words = searchWords(query)
        if (words.isEmpty()) return emptyList()
        return activities.asSequence()
            .filter { a -> (a.description + " " + a.heading).lowercase().let { text -> words.all { it in text } } }
            .take(limit).toList()
    }
}
