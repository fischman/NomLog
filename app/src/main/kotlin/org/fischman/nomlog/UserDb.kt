package org.fischman.nomlog

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

/** The user's data: diary, foods, saved meals, exercise, goals, settings. Backed up by Android Auto Backup. */
class UserDb(context: Context, name: String? = NAME) : SQLiteOpenHelper(context, name, null, 8) {
    private val db: SQLiteDatabase get() = writableDatabase

    override fun onCreate(db: SQLiteDatabase) {
        for (sql in SCHEMA) db.execSQL(sql)
    }

    // No install has a database older than version 5. Version 6 added recipes, 7 the steps of an exercise, 8 a
    // food's package size.
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 6) for (sql in RECIPE_SCHEMA) db.execSQL(sql)
        if (oldVersion < 7) for (sql in STEPS_SCHEMA) db.execSQL(sql)
        if (oldVersion < 8) for (sql in PACKAGE_SCHEMA) db.execSQL(sql)
    }

    // ---- settings

    fun setting(key: String): String? =
        db.rawQuery("SELECT value FROM setting WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun setSetting(key: String, value: String?) {
        if (value == null) {
            db.delete("setting", "key = ?", arrayOf(key))
        } else {
            db.execSQL("INSERT OR REPLACE INTO setting(key, value) VALUES(?, ?)", arrayOf(key, value))
        }
    }

    /** When user data last changed (ms since the epoch); 0 for a database nothing was ever changed in. */
    var modified: Long
        get() = setting("modified")?.toLongOrNull() ?: 0
        set(v) = setSetting("modified", v.toString())

    // ---- goals

    /** The goal in force on [date]: the latest one that started on or before it. */
    fun goalFor(date: LocalDate): Goal = db.rawQuery(
        "SELECT kcal, carb_pct, fat_pct, protein_pct, sodium_mg, sat_fat_pct, cholesterol_mg FROM goal " +
            "WHERE start_date <= ? ORDER BY start_date DESC LIMIT 1",
        arrayOf(date.toString()),
    ).use {
        if (it.moveToFirst()) {
            Goal(
                it.getDouble(0),
                it.getDouble(1),
                it.getDouble(2),
                it.getDouble(3),
                it.getDouble(4),
                it.getDouble(5),
                it.getDouble(6),
            )
        } else {
            Goal()
        }
    }

    /** Sets the goal from [from] on; earlier days keep theirs. The very first goal applies to all days. */
    fun setGoal(g: Goal, from: LocalDate) {
        val first = db.rawQuery("SELECT 1 FROM goal LIMIT 1", null).use { !it.moveToFirst() }
        db.execSQL(
            "INSERT OR REPLACE INTO goal(start_date, kcal, carb_pct, fat_pct, protein_pct, sodium_mg, sat_fat_pct, " +
                "cholesterol_mg) VALUES(?,?,?,?,?,?,?,?)",
            arrayOf<Any>(
                if (first) "0000-01-01" else from.toString(),
                g.kcal,
                g.carbPct,
                g.fatPct,
                g.proteinPct,
                g.sodiumMg,
                g.satFatPct,
                g.cholesterolMg,
            ),
        )
    }

    // ---- foods

    private fun food(c: Cursor, o: Int = 0) = Food(
        id = c.getLong(o), name = c.getString(o + 1), brand = c.getString(o + 2), servingDesc = c.getString(o + 3),
        servingAmount = if (c.isNull(o + 4)) null else c.getDouble(o + 4), servingUnit = c.getString(o + 5),
        per = Nutrients(
            c.getDouble(o + 6), c.getDouble(o + 7), c.getDouble(o + 8), c.getDouble(o + 9), c.getDouble(o + 10),
            c.getDouble(o + 14), c.getDouble(o + 15), c.getDouble(o + 16), c.getDouble(o + 17), c.getDouble(o + 18),
            parseMore(c.getString(o + 19)),
        ),
        custom = c.getInt(o + 11) != 0, barcode = if (c.isNull(o + 12)) null else c.getLong(o + 12), per100 = c.getInt(o + 13) != 0,
        packageAmount = if (c.isNull(o + 20)) null else c.getDouble(o + 20),
    )

    private fun values(f: Food) = ContentValues().apply {
        put("name", f.name)
        put("brand", f.brand)
        put("serving_desc", f.servingDesc)
        put("serving_amount", f.servingAmount)
        put("serving_unit", f.servingUnit)
        put("kcal", f.per.kcal)
        put("carb", f.per.carb)
        put("fat", f.per.fat)
        put("protein", f.per.protein)
        put("sodium", f.per.sodium)
        put("custom", if (f.custom) 1 else 0)
        put("barcode", f.barcode)
        put("sat_fat", f.per.satFat)
        put("trans_fat", f.per.transFat)
        put("poly_fat", f.per.polyFat)
        put("mono_fat", f.per.monoFat)
        put("cholesterol", f.per.cholesterol)
        put("more", f.per.moreText)
        put("per100", if (f.per100) 1 else 0)
        put("dedupe_key", f.key)
        put("package_amount", f.packageAmount)
    }

    fun food(id: Long): Food? =
        db.rawQuery("SELECT $FOOD_COLS FROM food f WHERE f.id = ?", arrayOf(id.toString())).use { if (it.moveToFirst()) food(it) else null }

    /**
     * The id of this food in the user database, copying it in if it is not there yet. A copy made before fat kinds
     * and cholesterol, or package sizes, were tracked gets them from [f].
     */
    fun internFood(f: Food): Long {
        if (f.id != 0L) return f.id
        val id = db.rawQuery("SELECT id FROM food WHERE dedupe_key = ? AND hidden = 0 LIMIT 1", arrayOf(f.key)).use {
            if (it.moveToFirst()) it.getLong(0) else null
        } ?: return db.insertOrThrow("food", null, values(f))
        if (f.per.hasFatDetail) {
            db.execSQL(
                "UPDATE food SET sat_fat = ?, trans_fat = ?, poly_fat = ?, mono_fat = ?, cholesterol = ? " +
                    "WHERE id = ? AND custom = 0 AND sat_fat = 0 AND trans_fat = 0 AND poly_fat = 0 AND mono_fat = 0 AND cholesterol = 0",
                arrayOf<Any>(f.per.satFat, f.per.transFat, f.per.polyFat, f.per.monoFat, f.per.cholesterol, id),
            )
        }
        if (f.per.more.isNotEmpty()) {
            db.execSQL(
                "UPDATE food SET more = ? WHERE id = ? AND custom = 0 AND more = ''",
                arrayOf<Any>(f.per.moreText, id),
            )
        }
        // A copy made before package sizes were known gets the food database's (F28).
        if (f.packageAmount != null) {
            db.execSQL(
                "UPDATE food SET package_amount = ? WHERE id = ? AND custom = 0 AND package_amount IS NULL",
                arrayOf<Any>(f.packageAmount, id),
            )
        }
        return id
    }

    /**
     * Creates or updates a custom food. Diary entries logged before an update keep the food as it was then: they
     * move to a hidden copy of the old version, as entries of a food-database food keep their copy when the database
     * changes. Saved meals and recipes follow the update: the recipes that contain the food are worked out again.
     * [used] counts the save as a use of the food, for the order of recent foods.
     */
    fun saveCustomFood(f: Food, used: Boolean = true): Long {
        val v = values(f.copy(custom = true)).apply { if (used) put("last_used", System.currentTimeMillis()) }
        if (f.id == 0L) return db.insertOrThrow("food", null, v)
        db.beginTransaction()
        try {
            val old = food(f.id)
            val logged = db.rawQuery("SELECT 1 FROM entry WHERE food_id = ? LIMIT 1", arrayOf(f.id.toString())).use { it.moveToFirst() }
            if (old != null && logged && old != f.copy(custom = true)) {
                val copy = db.insertOrThrow("food", null, values(old).apply { put("hidden", 1) })
                db.execSQL("UPDATE entry SET food_id = ? WHERE food_id = ?", arrayOf<Any>(copy, f.id))
            }
            db.update("food", v, "id = ?", arrayOf(f.id.toString()))
            if (old != f.copy(custom = true)) updateRecipesUsing(f.id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return f.id
    }

    /** Deleting a food hides it from search; diary entries and saved meals that use it keep it. Returns the undo. */
    fun hideFood(id: Long): () -> Unit {
        db.execSQL("UPDATE food SET hidden = 1 WHERE id = ?", arrayOf(id))
        return { db.execSQL("UPDATE food SET hidden = 0 WHERE id = ?", arrayOf(id)) }
    }

    /**
     * Foods the user has logged or created that match [query] (see [userFoodMatches]; [serving]: the food
     * database's), most recently used first.
     */
    fun recentFoods(query: String, serving: ServingSearch, limit: Int = 50, customOnly: Boolean = false): List<Food> =
        usedFoods(query, serving, limit, if (customOnly) "f.custom = 1" else "(f.last_used > 0 OR f.custom = 1)").map { it.first }

    /**
     * The user's foods matching [query] that were logged ([usedOnly]) or are custom foods and recipes, each with
     * when it was last logged (ms since the epoch; 0 for never), most recent first.
     */
    fun searchFoods(query: String, serving: ServingSearch, limit: Int, usedOnly: Boolean): List<Pair<Food, Long>> =
        usedFoods(query, serving, limit, if (usedOnly) "f.last_used > 0" else "(f.last_used > 0 OR f.custom = 1)")

    private fun usedFoods(query: String, serving: ServingSearch, limit: Int, which: String): List<Pair<Food, Long>> {
        val words = searchWords(query)
        // Every word in the name, brand or calories, or in the serving; userFoodMatches then checks serving words
        // whole, and that one word is in the name, brand or calories.
        val named = "(f.name || ' ' || f.brand || ' ' || CAST(round(f.kcal) AS INTEGER))"
        val where = StringBuilder("f.hidden = 0 AND $which")
        for (w in words) where.append(" AND ($named LIKE ? OR f.serving_desc LIKE ?)")
        return db.rawQuery(
            "SELECT $FOOD_COLS, f.last_used, $named FROM food f WHERE $where ORDER BY f.last_used DESC, f.name" +
                if (words.isEmpty()) " LIMIT $limit" else "",
            words.flatMap { listOf("%$it%", "%$it%") }.toTypedArray(),
        ).use { c ->
            buildList {
                while (size < limit && c.moveToNext()) {
                    val f = food(c)
                    if (words.isEmpty() || userFoodMatches(words, c.getString(FOOD_COL_COUNT + 1).lowercase(), f.servingDesc, serving)) {
                        add(f to c.getLong(FOOD_COL_COUNT))
                    }
                }
            }
        }
    }

    /** For each food ever logged and still in the diary, its latest entry's servings and unit code (see [Measure]). */
    fun lastAmounts(): Map<Long, Pair<Double, Int>> = db.rawQuery(
        "SELECT food_id, servings, in_units FROM entry WHERE id IN (SELECT max(id) FROM entry GROUP BY food_id)",
        null,
    ).use { c ->
        buildMap { while (c.moveToNext()) put(c.getLong(0), c.getDouble(1) to c.getInt(2)) }
    }

    fun foodByBarcode(barcode: Long): Food? = foodByBarcodes(barcode..barcode)

    /**
     * The food with a barcode in [barcodes] (see [storeItemBarcodes]): a custom food first, so that one made for a
     * barcode the food database has stays what it finds (F25); then the most recently used.
     */
    fun foodByBarcodes(barcodes: LongRange): Food? = db.rawQuery(
        "SELECT $FOOD_COLS FROM food f WHERE f.barcode BETWEEN ? AND ? AND f.hidden = 0 ORDER BY f.custom DESC, f.last_used DESC LIMIT 1",
        arrayOf(barcodes.first.toString(), barcodes.last.toString()),
    ).use { if (it.moveToFirst()) food(it) else null }

    // ---- diary

    fun entries(date: LocalDate): List<Entry> = db.rawQuery(
        "SELECT e.id, e.meal, e.servings, e.in_units, $FOOD_COLS FROM entry e JOIN food f ON f.id = e.food_id " +
            "WHERE e.date = ? ORDER BY e.meal, e.id",
        arrayOf(date.toString()),
    ).use { c ->
        List(c.count) {
            c.moveToPosition(it)
            Entry(c.getLong(0), date, c.getInt(1), food(c, 4), c.getDouble(2), c.getInt(3))
        }
    }

    fun addEntry(date: LocalDate, meal: Int, food: Food, servings: Double, unit: Int = IN_SERVINGS) {
        val foodId = internFood(food)
        db.execSQL(
            "INSERT INTO entry(date, meal, food_id, servings, in_units) VALUES(?,?,?,?,?)",
            arrayOf<Any>(date.toString(), meal, foodId, servings, unit),
        )
        db.execSQL("UPDATE food SET last_used = ? WHERE id = ?", arrayOf<Any>(System.currentTimeMillis(), foodId))
    }

    fun updateEntry(id: Long, servings: Double, unit: Int = IN_SERVINGS) =
        db.execSQL("UPDATE entry SET servings = ?, in_units = ? WHERE id = ?", arrayOf<Any>(servings, unit, id))

    fun deleteEntry(id: Long): () -> Unit = delete("entry", "id = ?", id.toString())

    /** Appends a copy of one meal's entries to another day and/or meal. Returns how many were copied. */
    fun copyMeal(fromDate: LocalDate, fromMeal: Int, toDate: LocalDate, toMeal: Int): Int {
        val n = entries(fromDate).count { it.meal == fromMeal }
        db.execSQL(
            "INSERT INTO entry(date, meal, food_id, servings, in_units) SELECT ?, ?, food_id, servings, in_units " +
                "FROM entry WHERE date = ? AND meal = ? ORDER BY id",
            arrayOf<Any>(toDate.toString(), toMeal, fromDate.toString(), fromMeal),
        )
        return n
    }

    /** Food totals per day over an inclusive date range. */
    fun foodTotals(from: LocalDate, to: LocalDate): Map<LocalDate, Nutrients> = db.rawQuery(
        "SELECT e.date, sum(f.kcal * e.servings), sum(f.carb * e.servings), sum(f.fat * e.servings), " +
            "sum(f.protein * e.servings), sum(f.sodium * e.servings), sum(f.sat_fat * e.servings), sum(f.trans_fat * e.servings), " +
            "sum(f.poly_fat * e.servings), sum(f.mono_fat * e.servings), sum(f.cholesterol * e.servings) " +
            "FROM entry e JOIN food f ON f.id = e.food_id " +
            "WHERE e.date BETWEEN ? AND ? GROUP BY e.date",
        arrayOf(from.toString(), to.toString()),
    ).use { c ->
        buildMap {
            while (c.moveToNext()) {
                put(
                    LocalDate.parse(c.getString(0)),
                    Nutrients(
                        c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getDouble(4), c.getDouble(5),
                        c.getDouble(6), c.getDouble(7), c.getDouble(8), c.getDouble(9), c.getDouble(10),
                    ),
                )
            }
        }
    }

    // ---- saved meals

    /** A saved meal; [lastUsed]: when it was last logged (ms since the epoch; 0 for never). */
    data class SavedMeal(val id: Long, val name: String, val items: List<Entry>, val lastUsed: Long = 0) {
        val nutrients get() = items.fold(Nutrients()) { a, e -> a + e.nutrients }
    }

    fun savedMeals(query: String = ""): List<SavedMeal> {
        val words = searchWords(query)
        val where = if (words.isEmpty()) "1" else words.joinToString(" AND ") { "name LIKE ?" }
        val used = db.rawQuery("SELECT key, value FROM setting WHERE key LIKE '$MEAL_USED%'", null).use { c ->
            buildMap { while (c.moveToNext()) c.getString(1).toLongOrNull()?.let { put(c.getString(0), it) } }
        }
        return db.rawQuery("SELECT id, name FROM saved_meal WHERE $where ORDER BY name", words.map { "%$it%" }.toTypedArray()).use { c ->
            List(c.count) {
                c.moveToPosition(it)
                c.getLong(0) to c.getString(1)
            }
        }.map { (id, name) ->
            SavedMeal(
                id,
                name,
                db.rawQuery(
                    "SELECT i.id, i.servings, i.in_units, $FOOD_COLS FROM saved_meal_item i " +
                        "JOIN food f ON f.id = i.food_id WHERE i.meal_id = ? ORDER BY i.id",
                    arrayOf(id.toString()),
                ).use { c ->
                    List(c.count) {
                        c.moveToPosition(it)
                        Entry(c.getLong(0), LocalDate.MIN, 0, food(c, 3), c.getDouble(1), c.getInt(2))
                    }
                },
                used["$MEAL_USED$id"] ?: 0,
            )
        }
    }

    /** Saves the given diary meal's current entries as a saved meal. */
    fun saveMealAs(name: String, date: LocalDate, meal: Int) {
        val id = db.insertOrThrow("saved_meal", null, ContentValues().apply { put("name", name) })
        db.execSQL(
            "INSERT INTO saved_meal_item(meal_id, food_id, servings, in_units) SELECT ?, food_id, servings, in_units " +
                "FROM entry WHERE date = ? AND meal = ? ORDER BY id",
            arrayOf<Any>(id, date.toString(), meal),
        )
    }

    /** Logs a saved meal: each of its foods becomes a separate diary entry, its amount multiplied by [times]. */
    fun logSavedMeal(mealId: Long, date: LocalDate, meal: Int, times: Double = 1.0) {
        db.execSQL(
            "INSERT INTO entry(date, meal, food_id, servings, in_units) SELECT ?, ?, food_id, servings * ?, in_units " +
                "FROM saved_meal_item WHERE meal_id = ? ORDER BY id",
            arrayOf<Any>(date.toString(), meal, times, mealId),
        )
        db.execSQL(
            "UPDATE food SET last_used = ? WHERE id IN (SELECT food_id FROM saved_meal_item WHERE meal_id = ?)",
            arrayOf<Any>(System.currentTimeMillis(), mealId),
        )
        setSetting("$MEAL_USED$mealId", System.currentTimeMillis().toString())
    }

    fun renameSavedMeal(id: Long, name: String) = db.execSQL("UPDATE saved_meal SET name = ? WHERE id = ?", arrayOf<Any>(name, id))

    fun deleteSavedMeal(id: Long): () -> Unit {
        val items = delete("saved_meal_item", "meal_id = ?", id.toString())
        val meal = delete("saved_meal", "id = ?", id.toString())
        val used = delete("setting", "key = ?", "$MEAL_USED$id")
        return {
            meal()
            items()
            used()
        }
    }

    // ---- recipes

    /** A recipe: [food] is it as a food (see [recipeFood]), made of [items] and making [servings] servings. */
    data class Recipe(val food: Food, val servings: Double, val items: List<Entry>)

    fun recipe(foodId: Long): Recipe? {
        val servings = db.rawQuery("SELECT servings FROM recipe WHERE food_id = ?", arrayOf(foodId.toString())).use {
            if (it.moveToFirst()) it.getDouble(0) else null
        } ?: return null
        val items = db.rawQuery(
            "SELECT i.id, i.servings, i.in_units, $FOOD_COLS FROM recipe_item i JOIN food f ON f.id = i.food_id " +
                "WHERE i.recipe_id = ? ORDER BY i.id",
            arrayOf(foodId.toString()),
        ).use { c ->
            List(c.count) {
                c.moveToPosition(it)
                Entry(c.getLong(0), LocalDate.MIN, 0, food(c, 3), c.getDouble(1), c.getInt(2))
            }
        }
        return Recipe(food(foodId) ?: return null, servings, items)
    }

    /** The food ids of all recipes. */
    fun recipeIds(): Set<Long> = db.rawQuery("SELECT food_id FROM recipe", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getLong(0)) }
    }

    /** The recipes that contain food [id], directly or inside other recipes: those it cannot itself contain. */
    fun recipesContaining(id: Long): Set<Long> {
        val out = mutableSetOf<Long>()
        val todo = ArrayDeque(listOf(id))
        while (todo.isNotEmpty()) {
            for (r in usersOf(todo.removeFirst())) if (out.add(r)) todo += r
        }
        return out
    }

    private fun usersOf(foodId: Long): List<Long> =
        db.rawQuery("SELECT DISTINCT recipe_id FROM recipe_item WHERE food_id = ?", arrayOf(foodId.toString())).use { c ->
            List(c.count) {
                c.moveToPosition(it)
                c.getLong(0)
            }
        }

    /**
     * Creates or updates a recipe from [base] (its id and name). Its nutrients are worked out from [items] (see
     * [recipeFood]); as for other custom foods, diary entries logged before an update keep the recipe as it was.
     */
    fun saveRecipe(base: Food, servings: Double, items: List<Entry>): Long {
        require(servings > 0 && items.isNotEmpty())
        db.beginTransaction()
        try {
            val foodIds = items.map { internFood(it.food) }
            require(
                base.id == 0L ||
                    foodIds.none {
                        it == base.id || it in recipesContaining(base.id)
                    },
            ) { "A recipe cannot contain itself" }
            val id = saveCustomFood(recipeFood(base, servings, items))
            db.execSQL("INSERT OR REPLACE INTO recipe(food_id, servings) VALUES(?, ?)", arrayOf<Any>(id, servings))
            db.delete("recipe_item", "recipe_id = ?", arrayOf(id.toString()))
            items.forEachIndexed { i, e ->
                db.execSQL(
                    "INSERT INTO recipe_item(recipe_id, food_id, servings, in_units) VALUES(?,?,?,?)",
                    arrayOf<Any>(id, foodIds[i], e.servings, e.unit),
                )
            }
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    /** Works out again the recipes that contain food [foodId], after it changed. */
    private fun updateRecipesUsing(foodId: Long) {
        for (r in usersOf(foodId)) {
            val recipe = recipe(r) ?: continue
            saveCustomFood(recipeFood(recipe.food, recipe.servings, recipe.items), used = false)
        }
    }

    // ---- exercise

    private fun exercise(c: Cursor) = Exercise(
        id = c.getLong(0), date = LocalDate.parse(c.getString(1)), category = c.getInt(2), name = c.getString(3),
        minutes = c.getDouble(4), kcal = c.getDouble(5), source = c.getString(6), type = c.getString(7),
        hcId = if (c.isNull(8)) null else c.getString(8), startMs = c.getLong(9), endMs = c.getLong(10),
        edited = c.getInt(11) != 0, deleted = c.getInt(12) != 0, pending = if (c.isNull(13)) null else c.getString(13),
        dupOk = c.getInt(14) != 0, steps = c.getLong(15),
    )

    private fun values(e: Exercise) = ContentValues().apply {
        put("date", e.date.toString())
        put("category", e.category)
        put("name", e.name)
        put("minutes", e.minutes)
        put("kcal", e.kcal)
        put("source", e.source)
        put("type", e.type)
        put("hc_id", e.hcId)
        put("start_ms", e.startMs)
        put("end_ms", e.endMs)
        put("edited", if (e.edited) 1 else 0)
        put("deleted", if (e.deleted) 1 else 0)
        put("pending", e.pending)
        put("dup_ok", if (e.dupOk) 1 else 0)
        put("steps", e.steps)
    }

    private fun exercises(where: String, args: Array<String>): List<Exercise> =
        db.rawQuery("SELECT $EXERCISE_COLS FROM exercise WHERE $where ORDER BY start_ms, id", args).use { c ->
            List(c.count) {
                c.moveToPosition(it)
                exercise(c)
            }
        }

    fun exercises(date: LocalDate): List<Exercise> = exercises("date = ? AND deleted = 0", arrayOf(date.toString()))

    fun exercises(from: LocalDate, to: LocalDate): List<Exercise> =
        exercises("date BETWEEN ? AND ? AND deleted = 0", arrayOf(from.toString(), to.toString()))

    /**
     * The activities the user entered by hand in a category, one per name (compared without regard to case), each
     * as its latest entry, latest first. That entry's minutes and calories are what a new entry of the name starts
     * from.
     */
    fun recentActivities(category: Int, limit: Int = 50): List<Exercise> =
        exercises("source = 'manual' AND deleted = 0 AND category = ?", arrayOf(category.toString()))
            .sortedWith(compareByDescending<Exercise> { it.date }.thenByDescending { it.id })
            .distinctBy { it.name.lowercase() }
            .filter { setting(recentRemoved(category, it.name)) == null }.take(limit)

    /** Takes [name] off [recentActivities], keeping its diary entries, until an entry of that name is added again. */
    fun removeRecentActivity(category: Int, name: String) = setSetting(recentRemoved(category, name), "1")

    private fun recentRemoved(category: Int, name: String) = "recent_removed:$category:${name.lowercase()}"

    /** Every entry that came from Health Connect, tombstones included. */
    fun syncedExercises(): List<Exercise> = exercises("hc_id IS NOT NULL", arrayOf())

    fun exerciseByHcId(hcId: String): Exercise? = exercises("hc_id = ?", arrayOf(hcId)).firstOrNull()

    fun saveExercise(e: Exercise): Long {
        if (e.id == 0L) {
            // Logging an activity again puts it back among the recent ones.
            if (e.source == "manual") setSetting(recentRemoved(e.category, e.name), null)
            return db.insertOrThrow("exercise", null, values(e))
        }
        db.update("exercise", values(e), "id = ?", arrayOf(e.id.toString()))
        return e.id
    }

    /** Deletes an exercise. A synced one is kept as a tombstone so that sync does not re-create it. Returns the undo. */
    fun deleteExercise(e: Exercise): () -> Unit {
        if (e.hcId == null) return delete("exercise", "id = ?", e.id.toString())
        saveExercise(e.copy(deleted = true, pending = null))
        return { saveExercise(e) }
    }

    /** Appends manual copies of one day's exercises in a category to another day. Returns how many were copied. */
    fun copyExercises(fromDate: LocalDate, category: Int, toDate: LocalDate): Int {
        val src = exercises(fromDate).filter { it.category == category }
        for (e in src) {
            saveExercise(
                Exercise(
                    date = toDate,
                    category = e.category,
                    name = e.name,
                    minutes = e.minutes,
                    kcal = e.kcal,
                    source = "manual",
                    type = e.type,
                ),
            )
        }
        return src.size
    }

    fun multipliers(): List<Multiplier> = db.rawQuery("SELECT kind, key, factor FROM multiplier ORDER BY kind, key", null).use { c ->
        List(c.count) {
            c.moveToPosition(it)
            Multiplier(c.getString(0), c.getString(1), c.getDouble(2))
        }
    }

    fun setMultiplier(m: Multiplier) =
        db.execSQL("INSERT OR REPLACE INTO multiplier(kind, key, factor) VALUES(?,?,?)", arrayOf<Any>(m.kind, m.key, m.factor))

    fun deleteMultiplier(m: Multiplier): () -> Unit = delete("multiplier", "kind = ? AND key = ?", m.kind, m.key)

    /** Deletes rows and returns a function that puts them back as they were, ids included. */
    private fun delete(table: String, where: String, vararg args: String): () -> Unit {
        val rows = db.rawQuery("SELECT * FROM $table WHERE $where", args).use { c ->
            List(c.count) {
                c.moveToPosition(it)
                ContentValues().also { v -> DatabaseUtils.cursorRowToContentValues(c, v) }
            }
        }
        db.delete(table, where, args)
        return { for (r in rows) db.insertWithOnConflict(table, null, r, SQLiteDatabase.CONFLICT_REPLACE) }
    }

    /** Raw access for export and import. */
    val raw: SQLiteDatabase get() = db

    companion object {
        const val NAME = "nomlog.db"

        /**
         * The setting that holds when saved meal <id> was last logged: "saved_meal_used:<id>", ms since the epoch.
         * A setting, not a column, so that the database and the export keep their versions (user, 2026-12-12).
         */
        const val MEAL_USED = "saved_meal_used:"
        const val FOOD_COLS = "f.id, f.name, f.brand, f.serving_desc, f.serving_amount, f.serving_unit, f.kcal, f.carb, " +
            "f.fat, f.protein, f.sodium, f.custom, f.barcode, f.per100, f.sat_fat, f.trans_fat, f.poly_fat, f.mono_fat, f.cholesterol, " +
            "f.more, f.package_amount"

        /** The number of columns [FOOD_COLS] has. */
        const val FOOD_COL_COUNT = 21
        const val EXERCISE_COLS = "id, date, category, name, minutes, kcal, source, type, hc_id, start_ms, end_ms, edited, " +
            "deleted, pending, dup_ok, steps"

        /** Tables in dependency order, as exported and imported. */
        val TABLES = listOf(
            "setting", "goal", "food", "entry", "saved_meal", "saved_meal_item", "recipe", "recipe_item", "exercise", "multiplier",
        )

        /**
         * A recipe is a custom food (food_id) whose nutrients are worked out from its items, divided by the servings
         * it makes. Item amounts are as in entry.
         */
        val RECIPE_SCHEMA = listOf(
            "CREATE TABLE recipe(food_id INTEGER PRIMARY KEY REFERENCES food(id), servings REAL NOT NULL)",
            "CREATE TABLE recipe_item(id INTEGER PRIMARY KEY, recipe_id INTEGER NOT NULL REFERENCES recipe(food_id), " +
                "food_id INTEGER NOT NULL REFERENCES food(id), servings REAL NOT NULL, in_units INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX recipe_item_food ON recipe_item(food_id)",
        )

        val STEPS_SCHEMA = listOf("ALTER TABLE exercise ADD COLUMN steps INTEGER NOT NULL DEFAULT 0")

        /** A food's package size, in its serving unit (Food.packageAmount); NULL if not known. */
        val PACKAGE_SCHEMA = listOf("ALTER TABLE food ADD COLUMN package_amount REAL")

        val SCHEMA = listOf(
            "CREATE TABLE setting(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
            // The goal in force from start_date until the next row's start_date.
            "CREATE TABLE goal(start_date TEXT PRIMARY KEY, kcal REAL NOT NULL, carb_pct REAL NOT NULL, fat_pct REAL NOT NULL, " +
                "protein_pct REAL NOT NULL, sodium_mg REAL NOT NULL, sat_fat_pct REAL NOT NULL DEFAULT 10, " +
                "cholesterol_mg REAL NOT NULL DEFAULT 300)",
            // Nutrients are per serving. serving_amount is the serving's size in serving_unit ('g' or 'ml'), if known.
            "CREATE TABLE food(id INTEGER PRIMARY KEY, name TEXT NOT NULL, brand TEXT NOT NULL DEFAULT '', " +
                "serving_desc TEXT NOT NULL, serving_amount REAL, serving_unit TEXT NOT NULL DEFAULT 'g', kcal REAL NOT NULL, " +
                "carb REAL NOT NULL, fat REAL NOT NULL, protein REAL NOT NULL, sodium REAL NOT NULL, " +
                "custom INTEGER NOT NULL DEFAULT 0, barcode INTEGER, per100 INTEGER NOT NULL DEFAULT 0, " +
                "last_used INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0, dedupe_key TEXT NOT NULL, " +
                // Parts of fat, in g, and cholesterol in mg; 0 also stands for "not given".
                "sat_fat REAL NOT NULL DEFAULT 0, trans_fat REAL NOT NULL DEFAULT 0, poly_fat REAL NOT NULL DEFAULT 0, " +
                "mono_fat REAL NOT NULL DEFAULT 0, cholesterol REAL NOT NULL DEFAULT 0, " +
                // The other nutrients the food's source lists, per serving: "key=value;key=value" (Nutrients.moreText).
                "more TEXT NOT NULL DEFAULT '')",
            "CREATE INDEX food_key ON food(dedupe_key)",
            "CREATE INDEX food_barcode ON food(barcode)",
            // servings is always a number of servings; in_units is the code of the Measure it was typed in (0 servings, 1 g/ml).
            "CREATE TABLE entry(id INTEGER PRIMARY KEY, date TEXT NOT NULL, meal INTEGER NOT NULL, " +
                "food_id INTEGER NOT NULL REFERENCES food(id), servings REAL NOT NULL, in_units INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX entry_date ON entry(date)",
            "CREATE TABLE saved_meal(id INTEGER PRIMARY KEY, name TEXT NOT NULL)",
            "CREATE TABLE saved_meal_item(id INTEGER PRIMARY KEY, meal_id INTEGER NOT NULL REFERENCES saved_meal(id), " +
                "food_id INTEGER NOT NULL REFERENCES food(id), servings REAL NOT NULL, in_units INTEGER NOT NULL DEFAULT 0)",
            // category: 0 cardio, 1 weightlifting. kcal is before any multiplier.
            "CREATE TABLE exercise(id INTEGER PRIMARY KEY, date TEXT NOT NULL, category INTEGER NOT NULL DEFAULT 0, " +
                "name TEXT NOT NULL, minutes REAL NOT NULL DEFAULT 0, kcal REAL NOT NULL, source TEXT NOT NULL DEFAULT 'manual', " +
                "type TEXT NOT NULL DEFAULT '', hc_id TEXT, start_ms INTEGER NOT NULL DEFAULT 0, end_ms INTEGER NOT NULL DEFAULT 0, " +
                "edited INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, pending TEXT, dup_ok INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX exercise_date ON exercise(date)",
            "CREATE INDEX exercise_hc ON exercise(hc_id)",
            // kind: 'name', 'source' or 'type'.
            "CREATE TABLE multiplier(kind TEXT NOT NULL, key TEXT NOT NULL, factor REAL NOT NULL, PRIMARY KEY(kind, key))",
        ) + RECIPE_SCHEMA + STEPS_SCHEMA + PACKAGE_SCHEMA
    }
}
