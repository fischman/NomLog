package org.fischman.nomlog

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * The user database and the food database (the fixture fooddb/make_fixture.py writes). Runs on the emulator,
 * inside the app (see .headless-local/device-test.sh); it uses its own database files, not the app's.
 */
@RunWith(AndroidJUnit4::class)
class DbTest {
    private lateinit var app: App
    private lateinit var db: UserDb
    private lateinit var foodFile: File
    private lateinit var foodDb: FoodDb
    private val day = LocalDate.of(2026, 11, 26)
    private val oats =
        Food(name = "Oats", servingDesc = "1/2 cup (40 g)", servingAmount = 40.0, per = Nutrients(150.0, 27.0, 3.0, 5.0, 0.0))

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = UserDb(app, null)
        foodFile = File(app.cacheDir, "fixture-foods.sqlite")
        InstrumentationRegistry.getInstrumentation().context.assets.open("foods.sqlite").use { input ->
            foodFile.outputStream().use { input.copyTo(it) }
        }
        foodDb = FoodDb(app, foodFile)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun fatKindsAndCholesterol() {
        val cheerios = foodDb.search("cheerios").single()
        // Fixture: per 100 g saturated 1.3, trans 0, poly 2.6, mono 2.1, cholesterol 10 mg; a serving is 39 g.
        assertEquals(1.3 * 0.39, cheerios.per.satFat, 1e-9)
        assertEquals(10 * 0.39, cheerios.per.cholesterol, 1e-9)
        // The other nutrients the fixture gives it, per 100 g: sugars 3.6 g, fiber 10.3 g, iron 28.9 mg, vitamin D
        // 3.6 µg, vitamin B12 4.82 µg.
        assertEquals(
            setOf(Nutrient.SUGARS, Nutrient.FIBER, Nutrient.IRON, Nutrient.VITAMIN_D, Nutrient.VITAMIN_B12),
            cheerios.per.more.keys,
        )
        assertEquals(3.6 * 0.39, cheerios.per.more.getValue(Nutrient.SUGARS), 1e-9)
        assertEquals(4.82 * 0.39, cheerios.per.more.getValue(Nutrient.VITAMIN_B12), 1e-9)
        assertTrue(foodDb.search("banana").single().per.more.isEmpty())
        // A food whose source gives none of them reads as 0.
        assertFalse(foodDb.search("banana").single().per.hasFatDetail)
        db.addEntry(day, 0, cheerios, 2.0)
        db.addEntry(day, 0, oats.copy(per = oats.per.copy(satFat = 0.5, transFat = 0.1, cholesterol = 4.0)), 1.0)
        val t = db.foodTotals(day, day).getValue(day)
        assertEquals(1.3 * 0.78 + 0.5, t.satFat, 1e-9)
        assertEquals(0.1, t.transFat, 1e-9)
        assertEquals(2.6 * 0.78, t.polyFat, 1e-9)
        assertEquals(2.1 * 0.78, t.monoFat, 1e-9)
        assertEquals(10 * 0.78 + 4, t.cholesterol, 1e-9)
        // The week totals come from SQL and leave the other nutrients out; the day's entries carry them.
        val fromEntries = db.entries(day).fold(Nutrients()) { a, e -> a + e.nutrients }
        assertEquals(t, fromEntries.copy(more = emptyMap()))
        assertEquals(28.9 * 0.78, fromEntries.more.getValue(Nutrient.IRON), 1e-9)
        assertEquals(5, fromEntries.more.size)
        db.setGoal(Goal(satFatPct = 7.0, cholesterolMg = 200.0), day)
        assertEquals(Goal(satFatPct = 7.0, cholesterolMg = 200.0), db.goalFor(day))
    }

    @Test
    fun rejectsAFoodDatabaseOfAnOlderFormat() {
        android.database.sqlite.SQLiteDatabase.openDatabase(
            foodFile.path,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
        ).use { d ->
            d.execSQL("DROP TABLE nutrients")
        }
        foodDb.open()
        assertFalse(foodDb.available)
        assertTrue(foodDb.error, foodDb.error!!.contains("older fooddb"))
        assertEquals(emptyList<Food>(), foodDb.search("cheerios"))
    }

    /** The database the app ships, read in place inside the installed APK. */
    @Test
    fun readsTheFoodDatabaseInsideTheApk() {
        val shipped = FoodDb(app)
        assertNull(shipped.error)
        assertTrue(shipped.available)
        assertTrue(shipped.count > 100_000)
        assertEquals(50, shipped.search("chicken").size)
        assertTrue(shipped.search("banana").any { it.name.contains("Banana", ignoreCase = true) })
    }

    @Test
    fun foodDbSearchAndBarcode() {
        assertTrue(foodDb.error, foodDb.available)
        assertEquals(5, foodDb.count)
        val yog = foodDb.search("chob yog").single()
        assertEquals("Greek Yogurt", yog.name)
        assertEquals("Chobani", yog.brand)
        assertEquals("1 container (150 g)", yog.servingDesc)
        assertEquals(110.0, yog.per.kcal, 0.5)
        // A number matches the kcal figure shown; foods with a serving rank before per-100 ones.
        assertEquals(listOf("Yogurt, strawberry"), foodDb.search("yoplait 80").map { it.name })
        assertEquals("170 g", foodDb.search("yoplait").single().servingDesc)
        val banana = foodDb.search("banana").single()
        assertTrue(banana.per100)
        assertEquals(89.0, banana.per.kcal, 1e-9)
        assertEquals(emptyList<Food>(), foodDb.search("zzz"))
        assertEquals(emptyList<Food>(), foodDb.search(" "))
        assertEquals("Cheerios Cereal", foodDb.byBarcode(barcodeNumber("016000275287")!!)?.name)
        assertEquals("ml", foodDb.byBarcode(49000028911L)?.servingUnit)
        assertNull(foodDb.byBarcode(1234567L))
    }

    @Test
    fun diaryAndCopy() {
        db.addEntry(day, 0, oats, 1.5)
        db.addEntry(day, 0, oats, 0.5, IN_WEIGHT)
        db.addEntry(day, 2, foodDb.search("cheerios").single(), 2.0)
        val entries = db.entries(day)
        assertEquals(3, entries.size)
        assertEquals(225.0, entries[0].nutrients.kcal, 1e-9)
        assertEquals("20 g", entries[1].quantityText)
        assertEquals(entries[0].food.id, entries[1].food.id) // the same food is stored once
        assertEquals(2, db.copyMeal(day, 0, day.plusDays(1), 3))
        assertEquals(listOf(3, 3), db.entries(day.plusDays(1)).map { it.meal })
        assertEquals(0, db.copyMeal(day.minusDays(1), 0, day, 0))
        db.updateEntry(entries[0].id, 2.0)
        db.deleteEntry(entries[1].id)
        assertEquals(300.0 + 280.0, db.foodTotals(day, day).getValue(day).kcal, 0.5)
        assertEquals(listOf("Cheerios Cereal", "Oats"), db.recentFoods("").map { it.name })
        // Each food's latest entry gives the amount it is offered with next time.
        assertEquals(listOf(2.0 to IN_SERVINGS, 0.5 to IN_WEIGHT), db.recentFoods("").map { db.lastAmounts()[it.id] })
        assertEquals(listOf("Oats"), db.recentFoods("oa 150").map { it.name })
    }

    @Test
    fun goalsKeepHistory() {
        assertEquals(Goal(), db.goalFor(day))
        db.setGoal(Goal(kcal = 1800.0), day.minusDays(10))
        assertEquals(1800.0, db.goalFor(day.minusDays(100)).kcal, 0.0) // the first goal covers all days
        db.setGoal(Goal(kcal = 2200.0), day)
        assertEquals(1800.0, db.goalFor(day.minusDays(1)).kcal, 0.0)
        assertEquals(2200.0, db.goalFor(day).kcal, 0.0)
        assertEquals(2200.0, db.goalFor(day.plusDays(30)).kcal, 0.0)
    }

    /** Editing a custom food leaves the diary entries logged before as they were; saved meals take the edit. */
    @Test
    fun editingACustomFoodKeepsPastEntries() {
        val id = db.saveCustomFood(oats)
        db.addEntry(day, 0, db.food(id)!!, 2.0)
        db.saveMealAs("Breakfast", day, 0)
        db.saveCustomFood(db.food(id)!!.copy(name = "Rolled oats", per = oats.per.copy(kcal = 100.0)))
        val past = db.entries(day).single()
        assertEquals("Oats" to 150.0, past.food.name to past.food.per.kcal)
        assertEquals(300.0, db.foodTotals(day, day).getValue(day).kcal, 1e-6)
        db.addEntry(day.plusDays(1), 0, db.food(id)!!, 1.0)
        assertEquals("Rolled oats", db.entries(day.plusDays(1)).single().food.name)
        assertEquals(listOf("Rolled oats"), db.recentFoods("oats").map { it.name }) // the old version is not offered
        assertEquals(200.0, db.savedMeals().single().nutrients.kcal, 1e-6)
        // An edit that changes nothing makes no copy.
        db.saveCustomFood(db.food(id)!!)
        assertEquals(id, db.entries(day.plusDays(1)).single().food.id)
    }

    @Test
    fun savedMealsAndCustomFoods() {
        val id = db.saveCustomFood(oats)
        db.saveCustomFood(db.food(id)!!.copy(name = "Rolled oats", barcode = 99999999L))
        assertEquals("Rolled oats", db.foodByBarcode(99999999L)?.name)
        db.addEntry(day, 1, db.food(id)!!, 1.0)
        db.addEntry(day, 1, foodDb.search("banana").single(), 1.2, IN_WEIGHT)
        db.saveMealAs("Porridge", day, 1)
        val meal = db.savedMeals("porr").single()
        assertEquals(2, meal.items.size)
        assertEquals(150.0 + 89.0 * 1.2, meal.nutrients.kcal, 1e-6)
        db.logSavedMeal(meal.id, day.plusDays(1), 0)
        assertEquals(listOf("Rolled oats", "Bananas, raw"), db.entries(day.plusDays(1)).map { it.food.name })
        assertEquals("120 g", db.entries(day.plusDays(1))[1].quantityText)
        db.hideFood(id)
        assertEquals(emptyList<Food>(), db.recentFoods("oats"))
        assertEquals(2, db.entries(day).size) // hidden foods stay in the diary
        db.deleteSavedMeal(meal.id)
        assertEquals(emptyList<UserDb.SavedMeal>(), db.savedMeals())
    }

    /**
     * A recipe is a custom food that the diary, saved meals and other recipes use like any other; editing an
     * ingredient changes the recipes that contain it, and past diary entries stay as they were.
     */
    @Test
    fun recipes() {
        val banana = foodDb.search("banana").single()
        val pudding = db.saveRecipe(
            Food(name = "Pudding", servingDesc = "", per = Nutrients()),
            2.0,
            listOf(Entry(date = day, meal = 0, food = oats, servings = 2.0), Entry(date = day, meal = 0, food = banana, servings = 1.0)),
        )
        assertEquals((300.0 + 89.0) / 2, db.food(pudding)!!.per.kcal, 1e-6)
        assertEquals(listOf("Oats", "Bananas, raw"), db.recipe(pudding)!!.items.map { it.food.name })
        assertEquals(setOf(pudding), db.recipeIds())
        db.addEntry(day, 0, db.food(pudding)!!, 1.0)
        db.saveMealAs("Dessert", day, 0)
        // A recipe in a recipe.
        val bowl = db.saveRecipe(
            Food(name = "Bowl", servingDesc = "", per = Nutrients()),
            1.0,
            listOf(
                Entry(date = day, meal = 0, food = db.food(pudding)!!, servings = 2.0),
                Entry(date = day, meal = 0, food = oats, servings = 1.0),
            ),
        )
        assertEquals(389.0 + 150.0, db.food(bowl)!!.per.kcal, 1e-6)
        assertEquals(setOf(bowl), db.recipesContaining(pudding))
        assertEquals(setOf(pudding, bowl), db.recipesContaining(db.recipe(pudding)!!.items[0].food.id))
        assertFalse(
            runCatching {
                db.saveRecipe(db.food(pudding)!!, 2.0, listOf(Entry(date = day, meal = 0, food = db.food(bowl)!!, servings = 1.0)))
            }.isSuccess,
        )

        // Oats at 100 kcal instead of 150: both recipes and the saved meal follow; the diary keeps what was logged.
        val oatsId = db.recipe(pudding)!!.items[0].food.id
        db.saveCustomFood(db.food(oatsId)!!.copy(per = oats.per.copy(kcal = 100.0)))
        assertEquals((200.0 + 89.0) / 2, db.food(pudding)!!.per.kcal, 1e-6)
        assertEquals(289.0 + 100.0, db.food(bowl)!!.per.kcal, 1e-6)
        assertEquals((200.0 + 89.0) / 2, db.savedMeals().single().nutrients.kcal, 1e-6)
        assertEquals((300.0 + 89.0) / 2, db.entries(day).single().food.per.kcal, 1e-6)

        // Export and import carry recipes; a merge of the same data adds none.
        val other = UserDb(app, null)
        ExportImport.import(other, ExportImport.export(db), replace = false)
        val imported = other.recipeIds().map { other.recipe(it)!! }.associateBy { it.food.name }
        assertEquals(setOf("Pudding", "Bowl"), imported.keys)
        assertEquals(listOf("Pudding", "Oats"), imported.getValue("Bowl").items.map { it.food.name })
        assertEquals("Nothing new to import", ExportImport.import(other, ExportImport.export(db), replace = false))
        assertEquals(2, other.recipeIds().size)
        other.close()
    }

    /** A database from before recipes (version 5) gets their tables, the steps column and entries' own nutrients. */
    @Test
    fun upgradeAddsRecipesAndSteps() {
        val name = "upgrade-test.db"
        app.deleteDatabase(name)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(name), null).use { old ->
            for (sql in UserDb.SCHEMA - (UserDb.RECIPE_SCHEMA + UserDb.STEPS_SCHEMA + UserDb.OWN_PER_SCHEMA).toSet()) old.execSQL(sql)
            old.version = 5
        }
        val upgraded = UserDb(app, name)
        assertEquals(emptySet<Long>(), upgraded.recipeIds())
        upgraded.saveRecipe(
            Food(name = "Pudding", servingDesc = "", per = Nutrients()),
            1.0,
            listOf(Entry(date = day, meal = 0, food = oats, servings = 1.0)),
        )
        assertEquals(1, upgraded.recipeIds().size)
        upgraded.saveExercise(Exercise(date = day, name = "Steps", kcal = 100.0, source = STEPS_SOURCE, hcId = "steps:$day", steps = 4000))
        assertEquals(4000L, upgraded.exerciseByHcId("steps:$day")!!.steps)
        upgraded.addEntry(day, 0, oats, 1.0)
        upgraded.saveMealAs("Oats", day, 0) // copies entry.per into saved_meal_item.per
        assertEquals(oats.per, upgraded.entries(day).single().food.per)
        upgraded.close()
        app.deleteDatabase(name)
    }

    @Test
    fun exercise() {
        val run = Exercise(date = day, name = "Run", minutes = 30.0, kcal = 300.0)
        val id = db.saveExercise(run)
        val synced =
            Exercise(date = day, name = "Ride", kcal = 500.0, source = "com.strava", type = "Biking", hcId = "abc", startMs = 1, endMs = 2)
        db.saveExercise(synced)
        assertEquals(2, db.exercises(day).size)
        db.setMultiplier(Multiplier("type", "Biking", 0.5))
        assertEquals(250.0, app.burned(db.exerciseByHcId("abc")!!, db.multipliers()), 0.0)
        assertEquals(2, db.copyExercises(day, CARDIO, day.plusDays(1)))
        assertTrue(db.exercises(day.plusDays(1)).all { it.source == "manual" && it.hcId == null })
        db.deleteExercise(db.exerciseByHcId("abc")!!)
        assertEquals(listOf(id), db.exercises(day).map { it.id })
        assertTrue(db.exerciseByHcId("abc")!!.deleted) // tombstone stops sync re-adding it
        db.deleteExercise(db.exercises(day).single())
        assertEquals(emptyList<Exercise>(), db.exercises(day))
    }

    @Test
    fun recentActivitiesAreTheLatestManualEntryPerName() {
        db.saveExercise(Exercise(date = day, name = "Volleyball", minutes = 90.0, kcal = 400.0))
        db.saveExercise(Exercise(date = day.plusDays(1), name = "Walk", minutes = 30.0, kcal = 100.0))
        db.saveExercise(Exercise(date = day.plusDays(2), name = "volleyball", minutes = 60.0, kcal = 300.0))
        db.saveExercise(Exercise(date = day.plusDays(3), name = "Ride", kcal = 500.0, source = "com.strava", hcId = "r1"))
        db.saveExercise(Exercise(date = day.plusDays(3), name = "Squats", category = WEIGHTS, kcal = 50.0))
        val recent = db.recentActivities(CARDIO)
        assertEquals(listOf("volleyball", "Walk"), recent.map { it.name })
        assertEquals(300.0, recent[0].kcal, 0.0)
        assertEquals(listOf("Squats"), db.recentActivities(WEIGHTS).map { it.name })
    }

    /**
     * mfp/mfp_to_nomlog.py's output of its sample (see mfp/test_mfp_to_nomlog.py) merges in: meals as entries with
     * their own nutrients, and exercises.
     */
    @Test
    fun mfpImport() {
        val json = InstrumentationRegistry.getInstrumentation().context.assets.open("mfp-import.json").use { it.reader().readText() }
        val jan1 = LocalDate.of(2026, 1, 1)
        db.addEntry(jan1, 0, oats, 1.0)
        assertEquals("Imported 1 food, 3 entry, 4 exercise", ExportImport.import(db, json, replace = false))
        assertEquals("Nothing new to import", ExportImport.import(db, json, replace = false))
        val (o, breakfast, snacks) = db.entries(jan1)
        assertEquals("Oats", o.food.name)
        assertEquals(listOf("MyFitnessPal", "MyFitnessPal"), listOf(breakfast.food.name, snacks.food.name))
        assertEquals("1 × meal total", breakfast.quantityText)
        assertEquals(
            Nutrients(300.0, 40.0, 10.0, 15.0, 400.0, 2.0, 0.0, 1.0, 3.0, 20.0, mapOf(Nutrient.FIBER to 5.0, Nutrient.SUGARS to 12.0)),
            breakfast.nutrients,
        )
        assertEquals(mapOf(Nutrient.FIBER to 2.0, Nutrient.SUGARS to 8.0, Nutrient.POTASSIUM to 300.0), snacks.nutrients.more)
        assertEquals(150.0 + 300.0 + 200.0, db.foodTotals(jan1, jan1).getValue(jan1).kcal, 1e-9)
        assertEquals(700.0, db.foodTotals(jan1, jan1.plusDays(2)).getValue(jan1.plusDays(2)).kcal, 1e-9)
        assertEquals(
            listOf(120.0 to "MyFitnessPal", 600.0 to "MyFitnessPal"),
            db.exercises(jan1).map { it.kcal to it.source },
        )
        assertEquals(WEIGHTS, db.exercises(jan1.plusDays(1)).single().category)
        assertEquals(6000L, db.exercises(jan1.plusDays(2)).single().steps)
        // Not offered as recent activities, which are the ones entered by hand.
        assertEquals(emptyList<Exercise>(), db.recentActivities(CARDIO))
        // The food is hidden: not offered in search.
        assertEquals(emptyList<Food>(), db.recentFoods("MyFitnessPal"))
        // Editing the amount scales the entry's own nutrients.
        db.updateEntry(snacks.id, 0.5)
        assertEquals(100.0, db.entries(jan1).last().nutrients.kcal, 1e-9)
        // Copies, saved meals and exports keep them.
        assertEquals(1, db.copyMeal(jan1, 3, day, 1))
        assertEquals(100.0, db.entries(day).single().nutrients.kcal, 1e-9)
        db.saveMealAs("MFP snack", jan1, 3)
        assertEquals(100.0, db.savedMeals().single().nutrients.kcal, 1e-9)
        db.logSavedMeal(db.savedMeals().single().id, day, 2)
        assertEquals(listOf(100.0, 100.0), db.entries(day).map { it.nutrients.kcal })
        val other = UserDb(app, null)
        ExportImport.import(other, ExportImport.export(db), replace = false)
        assertEquals(db.entries(day).map { it.nutrients }, other.entries(day).map { it.nutrients })
        assertEquals(1, other.savedMeals().single().items.size)
        assertEquals(100.0, other.savedMeals().single().nutrients.kcal, 1e-9)
        other.close()
    }

    /** An export from before entries could carry their own nutrients still imports. */
    @Test
    fun importsVersion3() {
        val json = """{"format":"nomlog","version":3,"tables":{"food":[{"id":7,"name":"Oats","brand":"","serving_desc":"1/2 cup (40 g)",
            "serving_amount":40.0,"serving_unit":"g","kcal":150.0,"carb":27.0,"fat":3.0,"protein":5.0,"sodium":0.0,"custom":0,
            "barcode":null,"per100":0,"last_used":1,"hidden":0,"dedupe_key":"${oats.key}","sat_fat":0.0,"trans_fat":0.0,"poly_fat":0.0,
            "mono_fat":0.0,"cholesterol":0.0,"more":""}],"entry":[{"id":3,"date":"$day","meal":0,"food_id":7,"servings":2.0,"in_units":0}]}}"""
        ExportImport.import(db, json, replace = false)
        assertEquals(300.0, db.entries(day).single().nutrients.kcal, 1e-9)
        ExportImport.import(db, json, replace = true)
        assertEquals(300.0, db.entries(day).single().nutrients.kcal, 1e-9)
    }

    @Test
    fun exportImport() {
        db.setGoal(Goal(kcal = 1900.0), day)
        db.addEntry(day, 0, oats, 1.0)
        db.saveMealAs("Breakfast usual", day, 0)
        db.saveExercise(Exercise(date = day, name = "Run", kcal = 300.0))
        db.setMultiplier(Multiplier("name", "Run", 0.9))
        app.let { db.setSetting("week_end_day", "6") }
        val json = ExportImport.export(db)

        val other = UserDb(app, null)
        other.addEntry(day, 1, oats.copy(name = "Rice"), 1.0)
        ExportImport.import(other, json, replace = false)
        assertEquals(listOf("Oats", "Rice"), other.entries(day).map { it.food.name })
        assertEquals(1900.0, other.goalFor(day).kcal, 0.0)
        assertEquals(1, other.savedMeals().single().items.size)
        assertEquals(1, other.exercises(day).size)
        // Merging the same export again adds nothing.
        assertEquals("Nothing new to import", ExportImport.import(other, json, replace = false))
        assertEquals(2, other.entries(day).size)

        ExportImport.import(other, json, replace = true)
        assertEquals(listOf("Oats"), other.entries(day).map { it.food.name })
        assertEquals("6", other.setting("week_end_day"))
        assertEquals(ExportImport.export(db), ExportImport.export(other))
        assertFalse(runCatching { ExportImport.import(other, "{\"format\":\"x\"}", true) }.isSuccess)
        assertNotNull(other.setting("week_end_day")) // a rejected import changes nothing
        other.close()
    }

    @Test
    fun deletionsCanBeUndone() {
        db.addEntry(day, 0, oats, 2.0)
        db.addEntry(day, 0, oats, 1.0, IN_WEIGHT)
        db.saveMealAs("Porridge", day, 0)
        val before = db.entries(day)
        val undoEntry = db.deleteEntry(before[0].id)
        assertEquals(1, db.entries(day).size)
        undoEntry()
        assertEquals(before, db.entries(day))

        val meal = db.savedMeals().single()
        val undoMeal = db.deleteSavedMeal(meal.id)
        assertEquals(emptyList<UserDb.SavedMeal>(), db.savedMeals())
        undoMeal()
        assertEquals(meal, db.savedMeals().single())

        val run = Exercise(date = day, name = "Run", kcal = 300.0)
        val manual = run.copy(id = db.saveExercise(run))
        val synced = run.copy(name = "Ride", source = "app", hcId = "h1").let { it.copy(id = db.saveExercise(it)) }
        val undo = listOf(db.deleteExercise(manual), db.deleteExercise(synced))
        assertEquals(emptyList<Exercise>(), db.exercises(day))
        assertTrue(db.exerciseByHcId("h1")!!.deleted)
        undo.forEach { it() }
        assertEquals(listOf(manual, synced), db.exercises(day))

        val rule = Multiplier("name", "Run", 0.5)
        db.setMultiplier(rule)
        val undoRule = db.deleteMultiplier(rule)
        assertEquals(emptyList<Multiplier>(), db.multipliers())
        undoRule()
        assertEquals(listOf(rule), db.multipliers())

        val id = db.saveCustomFood(oats.copy(custom = true))
        val undoFood = db.hideFood(id)
        assertEquals(0, db.recentFoods("", customOnly = true).size)
        undoFood()
        assertEquals(1, db.recentFoods("", customOnly = true).size)
    }
}
