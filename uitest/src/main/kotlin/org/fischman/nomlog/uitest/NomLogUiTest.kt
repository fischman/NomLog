package org.fischman.nomlog.uitest

import android.util.Log
import android.view.KeyEvent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * Drives NomLog through its UI on a device, against the real food database: searching and logging foods, custom
 * foods, saved meals, copying, exercise, goals, the weekly view, Health Connect sync, and export/import.
 *
 * Every test starts from cleared app data, so they run in any order (see ShuffledOrder).
 */
@RunWith(ShuffledOrder::class)
class NomLogUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val today = LocalDate.now()

    /** On failure, logs what was on screen; Gradle keeps each test's logcat. */
    @get:Rule(order = 0)
    val dumpOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            Log.e(TAG, "Screen at failure of ${description.methodName}:")
            for (line in screenText()) Log.e(TAG, "  $line")
        }
    }

    /** Leaves NomLog stopped with no data; each test then starts it the way it needs with [start]. */
    @Before
    fun setUp() {
        // UiAutomator otherwise waits for the UI to be quiet before every lookup; waitFor() polls instead.
        Configurator.getInstance().apply {
            waitForIdleTimeout = 0
            waitForSelectorTimeout = 0
        }
        // First, because the system takes a moment to finish with the stopped app (see launch()).
        stopAndClear()
    }

    /**
     * The add-food screen: typing a few letters finds foods in the database, and one is logged, edited by weight,
     * deleted and brought back; a typed barcode finds its food, and an unknown one offers to create a food with it;
     * "Quick Cal" logs calories alone; a long-pressed entry offers to delete it; "Scan barcode" hands over to Google
     * Play services.
     */
    @Test
    fun addFoodScreen() {
        start()
        addFoodTo("Lunch")
        // A result's name: not the search box (which also says "cheerios"), nor a "brand · serving" line, nor the
        // "Search the web for" button.
        val cheerios = By.clazz("android.widget.TextView")
            .text(Pattern.compile("(?!Search the web)[^·]*Cheerios[^·]*", Pattern.CASE_INSENSITIVE))
        val started = System.nanoTime()
        fill(0, "cheerios")
        waitFor(cheerios)
        Log.i(TAG, "search 'cheerios' showed results after ${(System.nanoTime() - started) / 1_000_000} ms")

        // A number narrows the list to foods showing that calorie figure.
        fill(0, "cheerios 140")
        waitFor(By.text("140"))
        poll { trailingNumbers().takeIf { it.isNotEmpty() && it.all { n -> n == "140" } } }
            ?: throw AssertionError("Expected only 140 kcal results, got ${trailingNumbers()}\n" + screenText().joinToString("\n"))

        // The circled × empties the search box.
        click(By.desc("Clear"))
        waitAbsent(By.text("140"))
        fill(0, "cheerios")
        val name = waitFor(cheerios).text
        tapTo(By.text(name), By.text("Add to Lunch"))
        val perServing = kcalShown()
        // The other nutrients the food lists are shown with it.
        waitFor(By.text("Sugars"))
        waitFor(By.text(Pattern.compile("[0-9.]+g")))
        // Its barcodes, below the nutrients; Save is on the calories line.
        waitFor(By.text(Pattern.compile("Barcodes? \\d{12,}.*")))
        val kcalLine = waitFor(By.text(Pattern.compile("\\d+ kcal"))).visibleBounds
        val save = waitFor(By.text("Save")).visibleBounds
        assertTrue(
            "Save $save beside the calories $kcalLine",
            save.centerY() in kcalLine.top..kcalLine.bottom && save.left >= kcalLine.right,
        )
        fill(0, "2")
        waitUntil("kcal doubles") { kcalShown() in (perServing * 2 - 1)..(perServing * 2 + 1) }
        click(By.text("Save"))
        backFromSearch(name)

        // In the diary, the entry is under Lunch and in the summary.
        waitFor(By.text(name))
        val eaten = perServing * 2
        waitFor(By.text(Pattern.compile("−${eaten - 1}|−$eaten|−${eaten + 1}")))

        // The day's totals of every nutrient, with how many entries count towards each.
        click(By.text("All nutrients"))
        waitFor(By.text("Sugars"))
        waitFor(By.text("from 1 of 1 entries"))
        click(By.text("←"))
        waitFor(By.text("Remaining"))

        // Edit: by weight, in g or oz, when the food has a serving size; then delete.
        tapTo(By.text(name), By.text("Edit entry"))
        find(By.text("servings"))?.let { unit ->
            tapTo(By.text("servings"), By.text("g")).tap()
            waitGone(By.text("servings"))
            fill(0, "10")
            waitUntil("kcal for 10 g") { kcalShown() in 1 until perServing }
            // ... or in oz, which restates the 10 g (0.353 oz).
            tapTo(By.text("g"), By.text("oz")).tap()
            waitUntil("10 g in oz") { field(0).text.toDoubleOrNull()?.let { it in 0.34..0.36 } == true }
        }
        click(By.text("Delete"))
        waitFor(By.text("Remaining"))
        waitAbsent(By.text(name))
        waitFor(By.text("−0"))

        // The deletion can be taken back.
        click(By.text("Undo"))
        waitFor(By.text(name))
        waitAbsent(By.text("−0"))
        waitGone(By.text("Undo"))

        // A barcode typed in the search box finds its food; an unknown one offers to create a food with it.
        addFoodTo("Snacks")
        fill(0, "073390000165")
        tapTo(By.text("Mentos Fruit"), By.text("Add to Snacks"))
        click(By.text("Save"))
        waitFor(By.text("Added Mentos Fruit"))
        fill(0, "99999999999999")
        waitFor(By.text("No food with barcode 99999999999999."))
        tapTo(By.text("Create food"), By.text("Barcode 99999999999999"))
        click(By.text("←"))
        waitFor(By.desc(Pattern.compile("Add to Snacks, .*")))
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        waitFor(By.text("Mentos Fruit"))

        // "Quick Cal" logs a number of calories, and nothing else, as "Generic", and stays on the add-food screen.
        addFoodTo("Dinner")
        click(By.text("Quick Cal"))
        waitFor(By.text("Calories"))
        fill(0, "250")
        click(By.text("Add"))
        waitFor(By.text("Added Generic, 250 kcal"))
        waitFor(By.desc("Add to Dinner, Today"))
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        scrollTo(By.text("Generic"))
        waitFor(By.text("250 kcal"))

        // Long-pressing an entry offers to delete it; Cancel leaves it, and the deletion can be undone.
        waitFor(By.text("Generic")).longClick()
        waitFor(By.text("Delete Generic?"))
        click(By.text("Cancel"))
        waitGone(By.text("Delete Generic?"))
        waitFor(By.text("Generic")).longClick()
        click(By.text("Delete"))
        waitAbsent(By.text("Generic"))
        click(By.text("Undo"))
        waitFor(By.text("Generic"))

        // "Scan barcode" hands over to Google Play services. On the emulator Play services never gets its scanner
        // module, so the scan itself cannot be tested here; what shows is either its scan screen or its refusal.
        addFoodTo("Breakfast")
        click(By.desc("Scan barcode"))
        waitUntil("Play services' answer") {
            find(By.text(Pattern.compile("Scan failed: .*module.*"))) != null || find(By.pkg("com.google.android.gms")) != null
        }
    }

    /**
     * A custom food is created and logged; the meal is saved and logged again as a saved meal. A food whose serving
     * is "1.5 cups" takes an amount in cups, and the diary entry keeps it in cups.
     */
    @Test
    fun customFoods() {
        start()
        logTestSoup()
        waitFor(By.text("600 / 2300mg"))
        waitFor(By.text("3 / 22g")) // saturated fat limit: 10% of 2000 kcal at 9 kcal/g
        waitFor(By.text("15 / 300mg"))

        menu("Breakfast", "Save as meal…")
        fill(0, "Soup combo")
        click(By.text("OK"))
        waitFor(By.text(Pattern.compile("Saved meal.*Soup combo.*")))

        // The saved meal is offered in search and logs its foods, in servings of the whole meal. Never logged yet, it
        // is not listed before anything is typed.
        addFoodTo("Lunch")
        waitFor(By.text("Test soup"))
        assertEquals(0, countAll(By.text("Soup combo")))
        fill(0, "combo")
        tapTo(By.text("Soup combo"), By.text("Servings"))
        waitFor(By.text("180 kcal"))
        fill(0, "2")
        waitFor(By.text("360 kcal"))
        fill(0, "1")
        waitFor(By.text("180 kcal"))
        click(By.text("Save"))
        backFromSearch("Soup combo")
        waitUntil("two entries") { countAll(By.text("Test soup")) == 2 }
        waitFor(By.text("−360"))

        // The week: today is the only day with food, so the total and the average are today's.
        toWeek()
        waitFor(By.text("Average"))
        waitUntil("360 kcal for today, total and average") { countAll(By.text("360")) == 3 }
        press(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(By.text("Remaining"))

        // A food whose serving is in cups. Saving a food made from a meal's search also logs one serving of it there.
        addFoodTo("Breakfast")
        click(By.text("New Food"))
        waitFor(By.text("Per serving:"))
        fill("Name", "Test cereal")
        fill("Serving, e.g. 1 cup", "1.5 cups")
        fill("Calories", "150")
        click(By.text("Save"))
        backFromSearch("Test cereal")
        waitFor(By.text("−510"))
        tapTo(By.text("Test cereal"), By.text("Edit entry"))
        waitFor(By.text("150 kcal"))

        // Tapping into the amount selects it, so a typed digit replaces it.
        field(0).tap()
        // The box selects its text a frame after it takes focus.
        waitUntil("the amount selected") { focusedFieldAllSelected() }
        device.pressKeyCode(KeyEvent.KEYCODE_2)
        waitUntil("the typed digit alone") { field(0).text == "2" }
        waitFor(By.text("300 kcal"))
        fill(0, "1")
        waitFor(By.text("150 kcal"))

        // Picking the unit restates the amount in it: one serving is 1.5 cups.
        tapTo(By.text("servings"), By.text("cups")).tap()
        waitUntil("1.5 cups") { field(0).text == "1.5" }
        fill(0, "0.85")
        waitFor(By.text("85 kcal"))
        click(By.text("Save"))
        waitFor(By.text("Remaining"))
        waitFor(By.text("−445"))

        tapTo(By.text("0.85 cups"), By.text("Edit entry"))
        assertEquals("0.85", field(0).text)
        waitFor(By.text("cups"))
        waitFor(By.text("85 kcal"))

        // Among recent foods it is listed with that amount, and picking it starts from it.
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        addFoodTo("Dinner")
        waitFor(By.desc("Add to Dinner, Today"))
        fill(0, "cereal")
        tapTo(By.text("0.85 cups"), By.text("85 kcal"))
        assertEquals("0.85", field(0).text)
        click(By.text("Save"))
        backFromSearch("Test cereal")
        waitFor(By.text("−530"))

        // The circled + logs that amount without asking.
        addFoodTo("Snacks")
        fill(0, "cereal")
        waitFor(By.text("0.85 cups"))
        click(By.desc("Quick add"))
        backFromSearch("Test cereal")
        waitFor(By.text("−615"))

        // A recipe of the two foods, making 2 servings: ingredients come from the food search, like a meal's.
        toSettings()
        tapTo(By.text("Custom recipes"), By.text("New")).tap()
        waitFor(By.text("Servings it makes"))
        fill(0, "Test stew")
        fill(1, "2")
        tapTo(By.text("Add ingredient"), By.text("Add to Test stew"))
        fill(0, "soup")
        tapTo(By.text("Test soup"), By.text("180 kcal"))
        fill(0, "2")
        waitFor(By.text("360 kcal"))
        click(By.text("Save"))
        waitFor(By.text("Added Test soup"))
        fill(0, "cereal")
        waitFor(By.text("0.85 cups"))
        click(By.desc("Quick add"))
        waitFor(By.text("Added Test cereal"))
        waitUntil("the + empties the search box") { field(0).text.let { it.isNullOrEmpty() || it == "Search foods" } }
        // ... and leaves the list as it was: an empty search would list Test soup.
        waitFor(By.text("Test cereal"))
        assertEquals(0, countAll(By.text("Test soup")))
        tapTo(By.text("←"), By.text("Servings it makes"))
        waitFor(By.text("Per serving: 223 kcal")) // (360 + 85) / 2
        // An ingredient's amount can be changed.
        tapTo(By.text("0.85 cups"), By.text("Edit ingredient"))
        fill(0, "1.7")
        waitFor(By.text("170 kcal"))
        tapTo(By.text("Save"), By.text("Per serving: 265 kcal"))
        // Save is on the Ingredients line.
        val ingredients = waitFor(By.text("Ingredients")).visibleBounds
        val save = waitFor(By.text("Save")).visibleBounds
        assertTrue(
            "Save $save beside Ingredients $ingredients",
            save.centerY() in ingredients.top..ingredients.bottom && save.left >= ingredients.right,
        )
        click(By.text("Save"))
        tapTo(By.text("Test stew"), By.text("Edit recipe"))
        waitFor(By.text("1.7 cups"))
        press(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(By.text("Custom recipes"))
        press(android.view.KeyEvent.KEYCODE_BACK)
        press(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(By.text("Remaining"))

        // The recipe is logged like any food: one serving.
        addFoodTo("Lunch")
        fill(0, "stew")
        tapTo(By.text("Test stew"), By.text("265 kcal"))
        click(By.text("Save"))
        backFromSearch("Test stew")
        waitFor(By.text("−880"))

        // Before anything is typed, saved meals and foods alike are listed most recently logged first (the saved
        // meal's food was logged with it, just before it).
        addFoodTo("Lunch")
        val before = recentNames()
        assertEquals(listOf("Test stew", "Test cereal", "Soup combo", "Test soup"), before)
        // Logging one leaves the list's order while the search is open; the next search shows it first.
        val name = recentTitles().getValue(before.last())
        device.findObjects(By.desc("Quick add")).minBy { abs(it.visibleCenter.y - name.visibleCenter.y) }.click()
        waitFor(By.text("Added ${before.last()}"))
        assertEquals(before, recentNames())
        // With text typed, what was logged comes first, most recently logged first, above database foods with shorter
        // names ("Soupe"). Typed a letter at a time, the list stays at its top.
        for (n in 1.."soup".length) {
            fill(0, "soup".take(n))
            quiet()
        }
        waitFor(By.text("Soupe"))
        assertFalse("the list is at its top", scrollPage(false))
        assertEquals(listOf("Test soup", "Soup combo"), recentNames("Test soup").take(2))
        assertTopRow("Test soup")
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        addFoodTo("Lunch")
        assertEquals(listOf(before.last()) + before.dropLast(1), recentNames())

        // Two servings of the saved meal: its food twice over.
        tapTo(By.text("Soup combo"), By.text("Servings"))
        fill(0, "2")
        waitFor(By.text("360 kcal"))
        click(By.text("Save"))
        backFromSearch("Soup combo")
        scrollTo(By.text(Pattern.compile("2 × .*")))
    }

    /** The food search's first row is [name]'s: its title is level with the topmost row's +. */
    private fun assertTopRow(name: String) {
        val plus = device.findObjects(By.desc("Quick add")).minBy { it.visibleBounds.top }.visibleBounds
        val title = recentTitles(name).getValue(name).visibleBounds
        assertTrue("$name $title beside the top + $plus", title.top < plus.bottom && title.bottom > plus.top)
    }

    /** The test's saved meal and foods in the food search, top to bottom. */
    private fun recentNames(shown: String = "Test stew"): List<String> =
        recentTitles(shown).entries.sortedBy { it.value.visibleBounds.top }.map { it.key }

    /**
     * The rows' titles of the test's saved meal and foods in the food search. The saved meal's row names its food,
     * Test soup, on the line below its title: that line is not a title. Waits for [shown] first.
     */
    private fun recentTitles(shown: String = "Test stew"): Map<String, UiObject2> {
        waitFor(By.text(shown))
        val meal = find(By.text("Soup combo"))?.visibleBounds
        return listOf("Soup combo", "Test soup", "Test cereal", "Test stew").mapNotNull { n ->
            device.findObjects(By.text(n)).firstOrNull { o ->
                meal == null || n != "Test soup" || abs(o.visibleBounds.top - meal.bottom) > meal.height()
            }?.let { n to it }
        }.toMap()
    }

    /**
     * A new food from photos of its package: the system camera app takes them, they go to Google Lens as one image,
     * and the JSON answer pasted from the clipboard fills the form.
     */
    @Test
    fun fillsANewFoodFromLabelPhotos() {
        start()
        addFoodTo("Breakfast")
        click(By.text("New Food"))
        waitFor(By.text("Paste food JSON"))

        for (n in 1..2) {
            if (n == 1) click(By.desc("Photograph the label")) else click(By.text("Another photo"))
            // The camera app asks about photo locations on its first start.
            waitUntil("camera ready") {
                find(By.text(Pattern.compile("(?i)no thanks")))?.tap()
                find(By.desc("Shutter")) != null
            }
            shoot()
            tapTo(By.desc("Done"), By.text("$n photo" + if (n == 1) "" else "s"))
        }
        click(By.text("Send"))
        waitUntil("Lens opens") { device.currentPackageName == GOOGLE_APP }
        // The two photos, put together into one. run-as needs a debuggable app, which debugRelease is not.
        val appInfo = instrumentation.context.packageManager.getApplicationInfo(APP, 0)
        if (appInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            assertTrue(shell("run-as $APP ls cache/photos").contains("label-all.jpg"))
        }
        var pressed = 0L
        waitUntil("back in NomLog", 20_000) {
            if (device.currentPackageName != APP && System.nanoTime() - pressed > 1_000_000_000L) {
                press(android.view.KeyEvent.KEYCODE_BACK)
                pressed = System.nanoTime()
            }
            find(By.text("Paste food JSON")) != null
        }

        // What Lens would answer, copied.
        val answer = "```json\n{\"name\": \"Label oats\", \"brand\": \"Uitest\", \"serving\": \"1/2 cup (40g)\", " +
            "\"serving_amount\": 40, \"serving_unit\": \"g\", \"calories\": 150, \"carbs_g\": 27, \"fat_g\": 3, " +
            "\"protein_g\": 5, \"sodium_mg\": 0, \"other\": {\"fiber\": 4}, \"barcode\": null}\n```"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            InstrumentationRegistry.getInstrumentation().context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("answer", answer))
        }
        click(By.text("Paste food JSON"))
        waitUntil("form filled") { field("Name").text == "Label oats" }
        assertEquals("Uitest", field("Brand (optional)").text)
        assertEquals("1/2 cup (40g)", field("Serving, e.g. 1 cup").text)
        assertEquals("40", field("Serving size (optional)").text)
        assertEquals("150", field("Calories").text)
        waitFor(By.text("Also: Fiber 4g"))
        click(By.text("Save"))
        backFromSearch("Label oats")
        waitFor(By.text("Label oats"))
        waitFor(By.text("−150"))
    }

    /**
     * A food the database knows the package size of takes an amount in packages (F28): Bob Evans mashed potatoes,
     * 150 kcal per 124 g serving, come in 680 g packages.
     */
    @Test
    fun offersAWholePackage() {
        start()
        addFoodTo("Lunch")
        fill(0, "075900005264")
        tapTo(By.text("Mashed Potatoes"), By.text(Pattern.compile("Servings of .*")))
        waitFor(By.text("150 kcal"))
        tapTo(By.text("servings"), By.text("package")).tap()
        waitGone(By.text("servings"))
        fill(0, "1")
        waitUntil("kcal of a package") { kcalShown() == 823 } // 150 × 680 / 124
        click(By.text("Save"))
        backFromSearch("Mashed Potatoes")
        waitFor(By.text(Pattern.compile(".*1 package")))
        // Editing the entry shows its amount in packages.
        tapTo(By.text("Mashed Potatoes"), By.text("Edit entry"))
        waitFor(By.text("package"))
        assertEquals("1", field(0).text)
        waitFor(By.text("823 kcal"))
    }

    /**
     * Pasted JSON with a barcode the food database has makes a custom food for it, which that barcode then finds
     * instead of the database's food (F25), even after the database's food is logged again.
     */
    @Test
    fun pastedBarcodeFindsTheCustomFood() {
        start()
        addFoodTo("Breakfast")
        fill(0, "016000275287")
        waitFor(By.text("Cheerios Cereal"))
        click(By.desc("Quick add"))
        waitFor(By.text("Added Cheerios Cereal"))

        click(By.text("New Food"))
        waitFor(By.text("Paste food JSON"))
        val answer = "{\"name\": \"Own cereal\", \"brand\": \"Uitest\", \"serving\": \"1 cup (28 g)\", \"serving_amount\": 28, " +
            "\"serving_unit\": \"g\", \"calories\": 110, \"carbs_g\": 22, \"fat_g\": 2, \"protein_g\": 3, \"sodium_mg\": 140, " +
            "\"barcode\": \"016000275287\"}"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            InstrumentationRegistry.getInstrumentation().context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("answer", answer))
        }
        click(By.text("Paste food JSON"))
        waitUntil("form filled") { field("Name").text == "Own cereal" }
        waitFor(By.text("Barcode 016000275287"))
        // Save is on the paste button's line, at its right.
        val pasteButton = waitFor(By.text("Paste food JSON")).visibleBounds
        val save = waitFor(By.text("Save")).visibleBounds
        assertTrue(
            "Save $save beside Paste $pasteButton",
            save.centerY() in pasteButton.top..pasteButton.bottom && save.left > pasteButton.right,
        )
        // A package size typed in (F28): ten servings of 28 g.
        fill("Package size (optional)", "280")
        click(By.text("Save"))
        waitFor(By.text("Added Own cereal"))

        // The database's food, logged again from a text search, is now used more recently than the custom food.
        fill(0, "cheerios cereal")
        val row = waitFor(By.text("Cheerios Cereal"))
        device.findObjects(By.desc("Quick add")).minBy { abs(it.visibleCenter.y - row.visibleCenter.y) }.click()
        waitFor(By.text("Added Cheerios Cereal"))

        fill(0, "016000275287")
        waitFor(By.text("Own cereal"))
        assertEquals(0, countAll(By.text("Cheerios Cereal")))
        // Its package size offers an amount in packages.
        tapTo(By.text("Own cereal"), By.text(Pattern.compile("Servings of .*")))
        tapTo(By.text("servings"), By.text("package")).tap()
        fill(0, "1")
        waitUntil("kcal of a package") { kcalShown() == 1100 }
    }

    /**
     * A food no database has: "Photograph the label" opens the camera on "New food"; "Search the web" opens Google
     * in the browser with the food's name, and "New food" behind it, where Google's JSON answer (as AI Mode gave it,
     * some keys with spaces) is pasted.
     */
    @Test
    fun searchesTheWebForAFood() {
        start()
        addFoodTo("Dinner")
        val dish = "Charbroiled organic firm tofu kabob by Panini Kabob Grill"
        fill(0, dish)
        waitFor(By.text("No matches"))
        // "Photograph the label" opens "New food" with the camera open; backing out of it leaves "New food".
        click(By.text("Photograph the label"))
        waitUntil("camera ready") {
            find(By.text(Pattern.compile("(?i)no thanks")))?.tap()
            find(By.desc("Shutter")) != null
        }
        press(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(By.text("Paste food JSON"))
        click(By.text("←"))
        fill(0, dish) // the search comes back empty
        // The first time, a dialog says what to do on Google; "Don't show this again" is kept.
        click(By.text("Search the web for \"$dish\""))
        waitFor(By.textStartsWith("1. Find the JSON in Google's AI Overview"))
        click(By.text("Don't show this again"))
        click(By.text("Search"))
        backFromBrowser()
        val answer = """{"name": "Charbroiled organic firm tofu kabob", "brand": "Panini Kabob Grill", "serving": "1 serving", """ +
            """"serving_amount": null, "serving_unit": null, "calories": 580, "carbs_g": 27, "fat_g": 46, "protein_g": 21, """ +
            """"sodium_mg": 480, "saturated_fat_g": 3, "trans_fat_g": 0, "polyunsaturated fat_g": null, "cholesterol mg": 5}"""
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            InstrumentationRegistry.getInstrumentation().context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("answer", answer))
        }
        click(By.text("Paste food JSON"))
        waitUntil("form filled") { field("Name").text == "Charbroiled organic firm tofu kabob" }
        assertEquals("Panini Kabob Grill", field("Brand (optional)").text)
        assertEquals("580", field("Calories").text)
        assertEquals("5", field("Cholesterol").text)
        click(By.text("Save"))
        backFromSearch("Charbroiled organic firm tofu kabob")
        waitFor(By.text("−580"))

        // The dialog is not shown again.
        addFoodTo("Snacks")
        fill(0, "zzz unknown dish")
        click(By.text("Search the web for \"zzz unknown dish\""))
        backFromBrowser()
    }

    /**
     * The search's title picks where foods go: tapping the meal offers the others, tapping the day opens the
     * calendar. The pick stays while other screens open from the search, the food goes there, and the diary shows
     * that day afterwards.
     */
    @Test
    fun changesTheMealAndDay() {
        start()
        addFoodTo("Lunch")
        tapTo(By.text("Lunch"), By.text("Dinner")).tap()
        waitFor(By.desc("Add to Dinner, Today"))
        // A day of this month, which the calendar opens on.
        val today = LocalDate.now()
        val (day, label) = if (today.dayOfMonth > 1) today.minusDays(1) to "Yesterday" else today.plusDays(1) to "Tomorrow"
        tapTo(By.text("Today"), By.text("OK"))
        click(By.text(Pattern.compile("(Today, )?" + Pattern.quote(day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy"))))))
        click(By.text("OK"))
        waitFor(By.desc("Add to Dinner, $label"))
        tapTo(By.text("New Food"), By.text("Per serving:"))
        click(By.text("←"))
        waitFor(By.desc("Add to Dinner, $label"))
        click(By.text("Quick Cal"))
        fill(0, "250")
        click(By.text("Add"))
        waitFor(By.text("Added Generic, 250 kcal"))
        // Back, the diary shows that day, with the food under Dinner.
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        waitFor(By.text(label))
        val dinner = scrollTo(By.text("Dinner")).visibleBounds.top
        assertTrue(scrollTo(By.text("Generic")).visibleBounds.top > dinner)
    }

    /**
     * A food made from a store's label for a weighed item is found by another package's label (another price). The
     * food database has no barcode of item 00085.
     */
    @Test
    fun findsAStoreItemByAnyPackage() {
        start()
        addFoodTo("Dinner")
        fill(0, "200085110896")
        waitFor(By.text("No food with barcode 200085110896."))
        tapTo(By.text("Create food"), By.text("Barcode 200085110896"))
        fill("Name", "Test salmon")
        fill("Calories", "240")
        click(By.text("Save"))
        waitFor(By.text("Added Test salmon"))
        fill(0, "200085123452") // item 00085 at $12.34
        tapTo(By.text("Test salmon"), By.text("Add to Dinner"))
    }

    /**
     * Waits for the browser, then goes back from it to "New food". Chrome's first run asks questions first; back
     * goes past them too, a press a second, so that none reaches NomLog.
     */
    private fun backFromBrowser() {
        waitUntil("the browser opens") { device.currentPackageName == "com.android.chrome" }
        var pressed = 0L
        waitUntil("back in NomLog", 20_000) {
            if (device.currentPackageName?.startsWith("org.fischman.nomlog") != true && System.nanoTime() - pressed > 1_000_000_000L) {
                press(android.view.KeyEvent.KEYCODE_BACK)
                pressed = System.nanoTime()
            }
            find(By.text("Paste food JSON")) != null
        }
    }

    /**
     * Taps the camera app's shutter until it shows "Done". The camera app sometimes drops a tap that comes as its
     * preview starts (it logs no EventTapOnShutterButton, and the screen does not change), so a tap that has not led
     * to "Done" within 4 s is repeated, up to 3 taps; a capture took up to 2.8 s in passing runs.
     */
    private fun shoot() = timed("shoot") {
        var taps = 0
        var lastTap = 0L
        poll(15_000) {
            device.findObject(By.desc("Done")) ?: run {
                if (taps < 3 && System.nanoTime() - lastTap > 4_000_000_000L) {
                    device.findObject(By.desc("Shutter"))?.let {
                        if (taps > 0) Log.w(TAG, "shutter tap ${taps + 1}: no Done after the last one")
                        tapAt(it.visibleCenter)
                        taps++
                        lastTap = System.nanoTime()
                    }
                }
                null
            }
        } ?: throw AssertionError("$taps shutter taps did not lead to Done\n" + screenText().joinToString("\n"))
    }

    /**
     * The add-food screen appends a chosen day's chosen meal, by default the day before's same meal. A diary meal is
     * copied to another day and meal, and copied from the day before.
     */
    @Test
    fun copiesMeals() {
        start()
        logTestSoup()
        click(By.text("›"))
        waitFor(By.text("Tomorrow"))
        addFoodTo("Breakfast")
        waitFor(By.desc("Add to Breakfast, Tomorrow"))

        // Copy from… defaults to the day before and this meal; a second copy is appended to the first.
        click(By.text("Copy from…"))
        waitFor(By.text("Copy to Breakfast from"))
        click(By.text("Copy"))
        waitFor(By.text("Copied 1 from Breakfast, Today"))
        // A tap while the last dialog is still going would land on it.
        waitGone(By.text("Copy to Breakfast from"))
        click(By.text("Copy from…"))
        waitFor(By.text("Copy to Breakfast from"))
        click(By.text("Copy"))
        waitFor(By.text("Copied 1 from Breakfast, Today"))
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        waitUntilNotNull("two Test soup entries") { countAll(By.text("Test soup")).takeIf { it == 2 } }

        // From the meal picked in the dialog.
        addFoodTo("Lunch")
        click(By.text("Copy from…"))
        waitFor(By.text("Copy to Lunch from"))
        click(By.text("Copy"))
        waitFor(By.text("Nothing in Lunch, Today"))
        waitGone(By.text("Copy to Lunch from"))
        click(By.text("Copy from…"))
        waitFor(By.text("Copy to Lunch from"))
        click(By.text("Breakfast"), last = true)
        click(By.text("Copy"))
        waitFor(By.text("Copied 1 from Breakfast, Today"))
        click(By.text("←"))
        waitFor(By.text("Remaining"))
        waitUntilNotNull("three Test soup entries") { countAll(By.text("Test soup")).takeIf { it == 3 } }

        // A meal's "Copy to…", from today to tomorrow's dinner.
        click(By.text("‹"))
        waitFor(By.text("Today"))
        menu("Breakfast", "Copy to…")
        waitFor(By.text("Copy"))
        // The dialog's own "next day" arrow is the lower of the two on screen.
        device.findObjects(By.text("›")).maxBy { it.visibleBounds.top }.tap()
        waitFor(By.text("Tomorrow"))
        click(By.text("Dinner"), last = true)
        click(By.text("Copy"))
        waitFor(By.text(Pattern.compile("Copied 1 to Dinner, Tomorrow")))
        click(By.text("›"))
        waitFor(By.text("Tomorrow"))
        waitUntilNotNull("four Test soup entries") { countAll(By.text("Test soup")).takeIf { it == 4 } }

        // Copy from yesterday, seen from the day after tomorrow: only tomorrow's dinner.
        click(By.text("›"))
        waitAbsent(By.text("Test soup"))
        menu("Dinner", "Copy from yesterday")
        waitFor(By.text("Test soup"))
        assertEquals(1, countAll(By.text("Test soup")))
    }

    /**
     * Tapping a nutrient bar, a fat kind under the bars, or a row of "All nutrients" lists the foods that gave that
     * nutrient, most first, with their shares.
     */
    @Test
    fun nutrientBreakdown() {
        start()
        logTestSoup()
        addFoodTo("Lunch")
        click(By.text("New Food"))
        waitFor(By.text("Per serving:"))
        fill("Name", "Test chips")
        fill("Calories", "150")
        fill("Sodium", "900")
        fill("Trans fat", "1.5")
        click(By.text("Save"))
        backFromSearch("Test chips")
        waitFor(By.text("Test chips"))

        click(By.text("Sodium"))
        waitFor(By.text("Sodium: 1500 mg"))
        val chips = waitFor(By.text("900 mg"))
        val soup = waitFor(By.text("600 mg"))
        assertTrue("most first", chips.visibleBounds.top < soup.visibleBounds.top)
        waitFor(By.text("60%"))
        waitFor(By.text("40%"))
        waitFor(By.text(Pattern.compile("Lunch · .*")))
        click(By.text("Close"))
        waitGone(By.text("Sodium: 1500 mg"))

        click(By.text("Protein"))
        waitFor(By.text("Protein: 0 g"))
        waitFor(By.text("No food logged today has any."))
        click(By.text("Close"))
        waitGone(By.text("Protein: 0 g"))

        // Each fat kind under the bars is its own target.
        click(By.text("Trans 1.5g"))
        waitFor(By.text("Trans fat: 1.5 g"))
        waitFor(By.text("100%"))
        click(By.text("Close"))
        waitGone(By.text("Trans fat: 1.5 g"))

        // The rows of the day's "All nutrients" screen.
        click(By.text("All nutrients"))
        click(By.text("Sodium"))
        waitFor(By.text("Sodium: 1500 mg"))
        waitFor(By.text("60%"))
        click(By.text("Close"))
    }

    /** Creates the custom food "Test soup" (180 kcal) and logs one serving for today's breakfast. */
    private fun logTestSoup() {
        addFoodTo("Breakfast")
        click(By.text("New Food"))
        waitFor(By.text("Per serving:"))
        fill("Name", "Test soup")
        fill("Calories", "180")
        fill("Carbs", "20")
        fill("Sodium", "600")
        fill("Saturated fat", "3")
        fill("Cholesterol", "15")
        // Saving it also logs one serving.
        click(By.text("Save"))
        backFromSearch("Test soup")
        waitFor(By.text("Test soup"))
    }

    /**
     * Getting around: swiping changes the day and the week; the week tables cover the kinds of fat; the pages under
     * Settings open. The launcher shortcut asks what to log and opens that "add" screen for today; back from there
     * is the diary, with the app still in front. Android backs the app up (to the emulator's local test transport),
     * and the Debug sync screen says when.
     */
    @Test
    fun navigationShortcutAndDebugScreen() {
        start()
        assertTrue("shortcut published", shell("dumpsys shortcut").contains("ShortcutInfo {id=log,"))
        // Swiping over the diary changes the day.
        swipe(next = true)
        waitFor(By.text("Tomorrow"))
        swipe(next = false)
        waitFor(By.text("Today"))
        toWeek()
        waitFor(By.text("Net kcal"))
        waitFor(By.text("Sat fat"))
        waitUntil("two tables") { countAll(By.text("Total")) == 2 }
        // Swiping over the week changes the week; weeks end on Sunday by default.
        val short = DateTimeFormatter.ofPattern("MMM d")
        fun week(end: LocalDate) = By.text("${end.minusDays(6).format(short)} – ${end.format(short)}")
        val sunday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
        waitFor(week(sunday))
        swipe(next = false)
        waitFor(week(sunday.minusDays(7)))
        swipe(next = true)
        waitFor(week(sunday))
        // Back leads to the diary, and its menu to Settings.
        press(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(By.text("Remaining"))
        toSettings()
        tapTo(By.text("Custom foods"), By.text("No custom foods yet."))
        press(android.view.KeyEvent.KEYCODE_BACK)
        tapTo(By.text("Custom recipes"), By.text("No recipes yet."))
        press(android.view.KeyEvent.KEYCODE_BACK)
        tapTo(By.text("Saved meals"), By.text(Pattern.compile("No saved meals yet.*")))
        press(android.view.KeyEvent.KEYCODE_BACK)
        appMenu("About")
        waitFor(By.text("Food data"))
        waitFor(By.text(Pattern.compile(".*Open Food Facts.*ODbL.*", Pattern.DOTALL)))
        waitFor(By.text("Source code: https://github.com/fischman/NomLog"))

        // The launcher shortcut, started the way a launcher starts one: its intent, in a cleared task.
        shell("am start -n $ACTIVITY -a org.fischman.nomlog.LOG -f 0x10008000")
        tapTo(By.text("Lunch"), By.desc("Add to Lunch, Today"))
        // The search box takes focus and brings the keyboard up; the first back closes that.
        waitUntil("keyboard up") { keyboardShown() }
        device.pressBack()
        waitUntil("keyboard down") { !keyboardShown() }
        waitFor(By.desc("Add to Lunch, Today"))
        device.pressBack()
        waitFor(By.text("Remaining"))
        shell("am start -n $ACTIVITY -a org.fischman.nomlog.LOG -f 0x10008000")
        waitFor(By.text("Log to"))
        tapTo(By.text("Exercise"), By.text("Add exercise"))
        device.pressBack()
        waitFor(By.text("Remaining"))

        // Android's backup, and the Debug sync screen.
        val before = LocalDate.now()
        val done = "Backup finished with result: Success"
        var result = shell("bmgr backupnow $APP") // Android stops the app for this
        if (!result.contains(done)) {
            // The emulator was not set up for it yet. (Not done up front: bmgr takes a second per call.)
            shell("bmgr enable true")
            shell("bmgr transport com.android.localtransport/.LocalTransport")
            result = shell("bmgr backupnow $APP")
        }
        assertTrue(result, result.contains(done))
        launch()
        appMenu("Debug sync")
        waitFor(By.text("Data last collected by Android"))
        // The date is the one before or after the backup, should midnight fall in between.
        waitFor(
            By.text(
                Pattern.compile("($before|${LocalDate.now()}) \\d\\d:\\d\\d:\\d\\d \\(backup\\); database \\d+\\.\\d kB; quota 25\\.0 MB"),
            ),
        )
        waitFor(By.text("none since this install"))
        waitFor(By.text("Health Connect"))
        waitFor(By.text("Sync last 24 hours"))
    }

    /**
     * Activities of the Compendium are offered when adding an exercise; the first one picked asks for the weight,
     * which works out its calories per minute, and is not asked again while the app runs (X22).
     */
    @Test
    fun compendiumActivities() {
        fun addExercise() {
            tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
            waitUntil("exercise form") { fields().size == 3 }
        }
        deleteOwnHealthRecords() // no weight in Health Connect
        start()
        // The first activity picked asks for the weight: 154 lb is 69.85 kg; 6 METs, 5 above resting, for 60 min.
        addExercise()
        fill(0, "volley comp")
        waitFor(By.text("6 MET")) // no weight yet
        tapTo(By.text("Volleyball, competitive, in gymnasium"), By.text("Your weight"))
        // In lb, the first unit: kg and back to lb.
        click(By.text("kg"))
        click(By.text("lb"))
        fill("Weight", "154")
        click(By.text("OK"))
        waitUntil("the activity named") { field(0).text == "Volleyball, competitive, in gymnasium" }
        fill(1, "60")
        waitUntil("349 kcal") { field(2).text == "349" }
        click(By.text("Save"))
        scrollToTop()
        waitFor(By.text("+349"))
        // The next one does not ask again: fencing, 6 METs, for 30 min. The list shows calories per hour, then for
        // the minutes.
        addExercise()
        fill(0, "fencing")
        waitFor(By.text("349 kcal/h"))
        fill(1, "30")
        waitFor(By.text("175 kcal"))
        click(By.text("Fencing, general"))
        waitUntil("175 kcal") { field(2).text == "175" }
        assertEquals(0, countAll(By.text("Your weight")))
        click(By.text("Save"))
        scrollToTop()
        waitFor(By.text("+524"))
    }

    /**
     * With access to weight in Health Connect, a Compendium activity's calories come from the latest weight there,
     * without asking; an activity entered before follows a later weight (X22).
     */
    @Test
    fun compendiumWeightFromHealthConnect() {
        fun addExercise() {
            tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
            waitUntil("exercise form") { fields().size == 3 }
        }
        deleteOwnHealthRecords()
        val now = Instant.now()
        writeWeight(now.minus(Duration.ofDays(2)), 90.0)
        writeWeight(now.minus(Duration.ofHours(1)), 80.0)
        start()
        shell("pm grant $APP android.permission.health.READ_WEIGHT")
        // Fencing, 6 METs, 5 above resting, at 80 kg for 60 min: 400 kcal.
        addExercise()
        fill(1, "60")
        fill(0, "fencing")
        waitFor(By.text("400 kcal"))
        click(By.text("Fencing, general"))
        waitUntil("400 kcal") { field(2).text == "400" }
        assertEquals(0, countAll(By.text("Your weight")))
        click(By.text("Save"))
        scrollToTop()
        waitFor(By.text("+400"))
        // A later weight, 70 kg: the activity entered before is offered at it, 350 kcal for its 60 min.
        writeWeight(now.minus(Duration.ofMinutes(1)), 70.0)
        addExercise()
        waitFor(By.text("60 min · 350 kcal"))
        click(By.text("Fencing, general"))
        waitUntil("350 kcal") { field(2).text == "350" }
        click(By.text("Save"))
        scrollToTop()
        waitFor(By.text("+750"))
        deleteOwnHealthRecords()
    }

    /**
     * Exercise entered by hand extends the budget. An activity entered by hand is offered for the next entry with its
     * minutes and calories; calories follow minutes at its rate, and typing calories changes the rate, which the entry
     * after that starts from. A goal change shows in the diary; the weekly view totals the week.
     */
    @Test
    fun manualExerciseGoalsAndWeek() {
        fun addExercise() {
            tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
            waitUntil("exercise form") { fields().size == 3 }
        }
        fun shows(minutes: String, kcal: String) = waitUntil("$minutes min, $kcal kcal in the form") {
            field(1).text == minutes &&
                field(2).text == kcal
        }
        start()
        addExercise()
        assertEquals(0, countAll(By.text("Recent")))
        fill(0, "Volleyball")
        fill(1, "90")
        fill(2, "400")
        click(By.text("Save"))
        scrollTo(By.text("Volleyball"))
        scrollToTop()
        waitFor(By.text("+400"))
        waitFor(By.text("2400")) // remaining: 2000 goal + 400 exercise
        waitFor(By.text("0 / 300g")) // carbs target follows the extended budget: 2400 × 50% / 4

        addExercise()
        waitFor(By.text("Recent"))
        click(By.text("90 min · 400 kcal"))
        shows("90", "400")
        fill(1, "45")
        shows("45", "200")
        fill(2, "250")
        fill(1, "90")
        shows("90", "500")
        // The circled × empties the name.
        click(By.desc("Clear"))
        waitUntil("name cleared") { field(0).text.isNullOrEmpty() || field(0).text == "Name" }
        fill(0, "Volleyball")
        click(By.text("Save"))
        scrollToTop()
        waitFor(By.text("+900"))

        // Typing the name fills nothing in, and the Compendium's activities stay listed under the user's own.
        addExercise()
        fill(0, "volleyball")
        scrollTo(By.text("Volleyball, competitive, in gymnasium"))
        assertEquals("", field(2).text.orEmpty().takeIf { it != "Calories" }.orEmpty())
        // Picking the recent one starts from it.
        scrollTo(By.text("90 min · 500 kcal")).tap()
        shows("90", "500")
        fill(1, "30")
        shows("30", "167")

        // The circled + logs the activity as it was last time, without the form.
        click(By.desc("Quick add"))
        scrollToTop()
        waitFor(By.text("+1400"))
        waitFor(By.text("3400"))

        // A long press takes an activity off the recent ones; the diary keeps its entries.
        addExercise()
        waitFor(By.text("90 min · 500 kcal")).longClick()
        tapTo(By.text("Remove"), By.clazz("android.widget.EditText"))
        waitGone(By.text("Recent"))
        click(By.text("←"))
        waitFor(By.text("+1400"))

        toSettings()
        waitFor(By.text("Goals"))
        fill(0, "1800")
        click(By.text("Save goals (from today)"))
        tapTo(By.text("←"), By.text("1800"))
        waitFor(By.text("3200"))

        toWeek()
        waitFor(By.text("Total"))

        // A day picked in the calendar (here the one it opens on, today) becomes the last day of the week shown,
        // and the arrows keep that alignment.
        val short = DateTimeFormatter.ofPattern("MMM d")
        fun week(end: LocalDate) = By.text("${end.minusDays(6).format(short)} – ${end.format(short)}")
        // The calendar opens on the month of the week's last day (weeks end on Sunday by default). Pick another day
        // of that month whose week still has today in it; there is none when today is a Sunday that ends a month.
        val sunday = today.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
        val end = (0L..6L).map { today.plusDays(it) }.firstOrNull { it != sunday && it.month == sunday.month } ?: sunday
        tapTo(By.desc("Pick a date"), By.text("OK"))
        click(By.text(Pattern.compile("(Today, )?" + Pattern.quote(end.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy"))))))
        click(By.text("OK"))
        waitFor(week(end))
        click(By.text("‹"))
        waitFor(week(end.minusDays(7)))
        click(By.text("›"))
        waitFor(week(end))
        // The diary has the same calendar; the week keeps its alignment meanwhile.
        click(By.text("←"))
        tapTo(By.desc("Pick a date"), By.text("Cancel")).tap()
        waitFor(By.text("Remaining"))
        toWeek()
        waitFor(week(end))
        // Net calories for today: no food, 1400 burned. A day without food does not count, so there is no average.
        waitFor(By.text("-1400"))
        assertEquals(0, countAll(By.text("Average")))
        click(By.text(today.format(DateTimeFormatter.ofPattern("EEE d"))))
        waitFor(By.text("Remaining"))
    }

    /** A running session of half an hour, written to Health Connect as a fitness app would, and NomLog showing it. */
    private inner class SyncedRun(kcal: Double, beforeStart: SyncedRun.() -> Unit = {}) {
        val end: Instant = Instant.now().minus(Duration.ofMinutes(5))
        val start: Instant = end.minus(Duration.ofMinutes(30))
        val date: LocalDate = start.atZone(ZoneId.systemDefault()).toLocalDate()
        private val id: String

        init {
            for (p in listOf("READ_EXERCISE", "READ_ACTIVE_CALORIES_BURNED", "READ_TOTAL_CALORIES_BURNED", "READ_STEPS")) {
                shell("pm grant $APP android.permission.health.$p")
            }
            deleteOwnHealthRecords() // what an earlier, failed run may have left
            id = writeSession("Uitest run", start, end, kcal)
            beforeStart()
            // The first sync is the one the app does when it opens.
            start()
            // Just after midnight the session belongs to yesterday's diary.
            if (date != today) tapTo(By.text("‹"), By.text("Yesterday"))
            scrollTo(By.text("Uitest run"))
        }

        /** The source app corrects the session's calories. */
        fun change(kcal: Double) {
            writeSession("Uitest run", start, end, kcal, id)
        }

        fun syncNow() {
            toSettings()
            click(By.text("Sync now"))
        }

        fun edit(kcal: String) {
            tapTo(By.text("Uitest run"), By.text("Edit exercise"), scroll = true)
            fill(2, kcal)
            click(By.text("Save"))
            scrollTo(By.text("Uitest run"))
        }

        /** Opens the debug screen from the app menu of the screen shown (the diary or Settings). */
        fun debugSync() {
            appMenu("Debug sync")
            waitFor(By.text("Sync log (newest sync first)"))
        }

        fun logged(what: String) = waitFor(By.text(Pattern.compile(".*" + Pattern.quote(what) + ".*", Pattern.DOTALL)))

        fun diary() {
            click(By.text("←"))
            scrollTo(By.text("Uitest run"))
        }
    }

    /**
     * A session another app wrote to Health Connect appears in the diary with its calories; a multiplier scales it;
     * deleting the session at the source leaves the entry.
     */
    @Test
    fun syncsExerciseFromHealthConnect() {
        val run = SyncedRun(321.0)
        waitFor(By.text("321"))
        waitFor(By.text(Pattern.compile("30 min · ${Pattern.quote(instrumentation.context.packageName)}")))

        // Halve running.
        toSettings()
        scrollTo(By.text("Exercise multipliers")).tap()
        waitFor(By.text("Add rule"))
        click(By.text("Running")) // suggested from the synced entry's type
        fill({ fields().last() }, "0.5")
        click(By.text("Add"))
        waitFor(By.text("type: Running"))
        press(android.view.KeyEvent.KEYCODE_BACK)
        run.diary()
        waitFor(By.text("161")) // 321 × 0.5, rounded
        scrollToTop()
        waitFor(By.text("+161"))

        // Deleted at the source: the entry stays. The log tells when the sync has seen the deletion.
        deleteOwnHealthRecords()
        run.syncNow()
        run.debugSync()
        run.logged("its entry \"Uitest run\" on ${run.date} is kept")
        press(android.view.KeyEvent.KEYCODE_BACK)
        run.diary()
        waitFor(By.text("161"))
    }

    /**
     * Steps from Health Connect make a daily "Steps" entry at the rate set in Settings, which can be worked out there
     * from weight and step length. Steps taken during a synced session, and the steps a day does not count, are left
     * out. A new rate applies to the entry at once.
     */
    @Test
    fun countsStepsOutsideSessions() {
        SyncedRun(300.0) {
            writeSteps(start, end, 3000) // during the run: its own calories count
            writeSteps(end, end.plus(Duration.ofMinutes(4)), 4000)
        }
        toSettings()
        tapTo(By.text("Steps"), By.text("Calories per 1000 steps"), scroll = true)
        fill("Weight", "70")
        fill("Step length", "75")
        click(By.text("Use")) // 0.5 kcal/kg/km × 70 kg × 0.75 m = 26.25
        waitUntil("rate taken") { field("Calories per 1000 steps").text == "26.3" }
        fill("Steps a day not counted", "1000")
        click(By.text("Save"))
        waitFor(By.text("26.3 kcal per 1000 steps"))
        click(By.text("←"))
        scrollTo(By.text("4,000 steps"))
        waitFor(By.text("79")) // (4000 − 1000) × 26.3 / 1000

        toSettings()
        tapTo(By.text("Steps"), By.text("Calories per 1000 steps"), scroll = true)
        fill("Steps a day not counted", "")
        click(By.text("Save"))
        click(By.text("←"))
        scrollTo(By.text("4,000 steps"))
        waitFor(By.text("105")) // 4000 × 26.3 / 1000
    }

    /**
     * The source changes a synced entry that the user edited: the entry asks which values to keep. "Keep mine"
     * holds, also when the session is read again; a further change asks again, and "Use synced" takes it.
     */
    @Test
    fun syncConflictKeepsMineOrUsesSynced() {
        val run = SyncedRun(300.0)
        val differs = By.text("Health Connect has different values. Tap to choose.")
        run.edit("250")
        waitFor(By.text("250"))
        run.change(500.0)
        run.syncNow()
        click(By.text("←"))
        tapTo(differs, By.text(Pattern.compile("Health Connect now reports: Uitest run, .* min, 500 kcal")), scroll = true)
        click(By.text("Keep mine"))
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("250"))
        waitGone(differs)

        // Reading the same session again does not bring the question back.
        run.debugSync()
        waitFor(By.text("Permission READ_EXERCISE"))
        click(By.text("Sync last 24 hours"))
        run.logged("\"Keep mine\" was chosen for these values")
        run.logged("1 sessions, 0 changed in the diary")
        run.diary()
        waitFor(By.text("250"))
        assertNull(find(differs))

        run.change(700.0)
        run.syncNow()
        click(By.text("←"))
        tapTo(differs, By.text(Pattern.compile("Health Connect now reports: Uitest run, .* min, 700 kcal")), scroll = true)
        click(By.text("Use synced"))
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("700"))
        assertNull(find(differs))
    }

    /**
     * Export writes all data to a file chosen in the system file picker. Import reads a file chosen there; Replace
     * puts its data in place of what was there, and can be undone.
     */
    @Test
    fun exportsAndImportsThroughTheFilePicker() {
        // What an earlier run may have left in Downloads. find, because these commands do not go through a shell
        // that would expand the wildcard.
        shell("find /sdcard/Download -name nomlog-*.json -delete")
        instrumentation.context.contentResolver.delete(downloads, null, null) // the files this app put there
        // The file picker opens in the folder it was last used in, if that is still there: the backup test's.
        shell("rm -rf $BACKUP_DIR")
        // What Export writes (ExportImport.kt), reduced to one exercise.
        writeDownload(
            "nomlog-to-import.json",
            """{"format": "nomlog", "version": 3, "tables": {"exercise": [
            {"date": "$today", "name": "Imported walk", "minutes": 30, "kcal": 123}]}}""",
        )
        start()
        tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
        waitUntil("exercise form") { fields().size == 3 }
        fill(0, "Exported walk")
        fill(2, "321")
        click(By.text("Save"))
        scrollTo(By.text("Exported walk"))

        toSettings()
        tapOut(By.text("Export"))
        // The system picker, with the suggested file name filled in.
        tapAndLeave(waitFor(By.text(Pattern.compile("(?i)save")).clickable(true), 20_000))
        waitFor(By.text("Exported"))
        dismiss("OK")
        val exported = shell("cat /sdcard/Download/nomlog-$today.json")
        assertTrue(exported, exported.contains("\"format\": \"nomlog\"") && exported.contains("Exported walk"))

        tapOut(By.text("Import"))
        tapAndLeave(waitFor(By.text("nomlog-to-import.json"), 20_000))
        waitFor(By.text("Merge"))
        tapTo(By.text("Replace"), By.text(Pattern.compile("Imported .*1 exercise.*")))
        dismiss("OK")
        click(By.text("←"))
        scrollTo(By.text("Imported walk"))
        waitFor(By.text("+123"))
        assertEquals(0, countAll(By.text("Exported walk")))
        // Replace can be undone, while its bar shows (about 10 s).
        click(By.text("Undo"))
        waitAbsent(By.text("Imported walk"))
        waitFor(By.text("Exported walk"))
    }

    /**
     * The user picks a backup folder; the backup file is written there when the app is left, brought back after the
     * app's data is lost once the folder is picked again, and replaced by the next backup.
     */
    @Test
    fun backupFileBringsDataBack() {
        // What an earlier run may have left. (Two commands: these do not go through a shell.)
        shell("rm -rf $BACKUP_DIR")
        shell("mkdir -p $BACKUP_DIR")
        start()
        chooseBackupFolder()

        tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
        waitUntil("exercise form") { fields().size == 3 }
        fill(0, "Backed-up walk")
        fill(2, "123")
        click(By.text("Save"))
        val name = "Backed-up walk"
        waitFor(By.text(name))
        press(android.view.KeyEvent.KEYCODE_HOME)
        // The file itself, complete: while it is being written there is only $BACKUP.tmp.
        waitUntil("backup file written") { shell("cat $BACKUP_DIR/$BACKUP").contains(name) }

        // What a reinstall leaves: no app data, and the file.
        stopAndClear()
        start()
        chooseBackupFolder()
        waitFor(By.text("Restored data from the local copy Documents/NomLog/$BACKUP"))
        scrollTo(By.text(name))

        // A second backup replaces the first and leaves nothing else behind.
        tapTo(By.text(name), By.text("Edit exercise"))
        fill(2, "456")
        click(By.text("Save"))
        waitFor(By.text("456"))
        press(android.view.KeyEvent.KEYCODE_HOME)
        waitUntil("backup file replaced") {
            shell("cat $BACKUP_DIR/$BACKUP").contains("456") && shell("ls $BACKUP_DIR").trim() == BACKUP
        }

        // A backup file from a newer NomLog: the app only says so, and closes, leaving the file as it was.
        shell("sed -i s/\"version\":.[0-9]*,/\"version\":999,/ $BACKUP_DIR/$BACKUP")
        val newer = shell("cat $BACKUP_DIR/$BACKUP")
        assertTrue(newer, newer.contains("\"version\":999,"))
        shell("am force-stop $APP")
        launch(expect = By.text("Newer data"))
        waitFor(By.text(Pattern.compile(".*written by a newer NomLog \\(data format 999;.*", Pattern.DOTALL)))
        click(By.text("Close"))
        waitLeft(APP)
        assertEquals(newer, shell("cat $BACKUP_DIR/$BACKUP"))
        assertEquals(BACKUP, shell("ls $BACKUP_DIR").trim())
        shell("rm -rf $BACKUP_DIR")
    }

    // ---- driving the app

    private fun start() = launch()

    /** Picks Documents/NomLog in the system's folder picker, as the user does once per install. */
    private fun chooseBackupFolder() {
        val picker = tapTo(By.text("Choose local copy folder"), By.text("NomLog")).applicationPackage
        tapTo(By.text("NomLog"), By.text(Pattern.compile("(?i)use this folder"))).tap()
        click(By.text(Pattern.compile("(?i)allow")))
        waitLeft(picker)
        waitFor(By.text("Remaining"))
        waitGone(By.text("Choose local copy folder"))
    }

    private var cleared = false

    /** Stops NomLog and deletes its data, as the system would on an uninstall. */
    private fun stopAndClear() {
        shell("am force-stop $APP")
        shell("pm clear $APP")
        cleared = true
    }

    /** Starts NomLog and waits for [expect]: by default the diary's. */
    private fun launch(expect: BySelector = By.text("Remaining")) {
        // After `pm clear` the app's old task lingers for about a third of a second, and its removal kills every
        // process of the app alive at that moment, including one just started for this test. So wait it out.
        if (cleared) waitUntil("NomLog's old task removed") { !shell("dumpsys activity activities").contains(OLD_TASK) }
        cleared = false
        // Not `am start -W`: if the start fails it blocks for 10 s.
        shell("am start -n $ACTIVITY")
        val started = System.nanoTime()
        // Whether the process died is checked twice a second, after the first: a shell command takes 20 ms.
        var checked = started
        val up = poll(20_000) {
            val now = System.nanoTime()
            if (device.findObject(expect) != null) {
                true
            } else if (now - started > 1_000_000_000 && now - checked > 500_000_000) {
                checked = now
                if (shell("pidof $APP").isBlank()) false else null
            } else {
                null
            }
        } ?: throw AssertionError("NomLog did not start\n" + screenText().joinToString("\n"))
        if (!up) throw AssertionError("NomLog's process died as it started")
        // The home screen may still be closing behind the app's first frame.
        waitLeft(device.launcherPackageName)
    }

    /**
     * Opens the food search for a meal of the day shown, by the meal's "Add food": the first one below its header,
     * scrolled to.
     */
    private fun addFoodTo(meal: String) {
        scrollTo(By.text(meal))
        val add = waitUntilNotNull("Add food under $meal") {
            val headers = MEALS.associateWith { find(By.text(it))?.visibleBounds?.top }
            val mine = headers[meal]
            // The first "Add food" below the meal's header (or, with the header scrolled off the top, below the
            // top), with no other meal's header between.
            val first = device.findObjects(By.text("Add food")).filter { it.visibleBounds.top > (mine ?: Int.MIN_VALUE) }
                .minByOrNull { it.visibleBounds.top }
            val between = first != null &&
                headers.any { (m, top) ->
                    m != meal && top != null && top > (mine ?: Int.MIN_VALUE) && top < first.visibleBounds.top
                }
            when {
                first != null && !between && (mine != null || headers.values.all { it == null || it > first.visibleBounds.top }) -> first
                else -> {
                    scrollBy(list()?.bounds?.height()?.div(3) ?: 0)
                    null
                }
            }
        }
        add.tap()
        waitFor(By.desc(Pattern.compile("Add to $meal, .*")))
    }

    /** After logging from a meal's search, which stays open and says what was added: back to the diary. */
    private fun backFromSearch(added: String) {
        waitFor(By.text(Pattern.compile("Add to .*")))
        waitFor(By.text("Added $added"))
        click(By.text("←"))
        waitFor(By.text("Remaining"))
    }

    /** Picks an item from a diary section's ⋮ menu. */
    private fun menu(section: String, item: String) {
        scrollTo(By.text(section))
        click(By.desc("$section menu"))
        click(waitFor(By.text(item)))
    }

    /** From the diary to the week, by the calories at the top of the summary. */
    private fun toWeek() {
        if (find(By.text("Remaining")) == null) scrollToTop()
        tapTo(By.text("Remaining"), By.text("Net kcal"))
    }

    /** From the diary to Settings, by the gear in the top bar. */
    private fun toSettings() {
        appMenu("Settings")
        waitFor(By.text("Goals"))
    }

    /** Picks an item from the ⋮ menu in the top bar. */
    private fun appMenu(item: String) {
        tapTo(By.desc("Menu"), By.text(item)).tap()
    }

    /** A sideways swipe over the middle of the screen: to the left for the next day or week. */
    private fun swipe(next: Boolean) {
        val (w, h) = device.displayWidth to device.displayHeight
        val (from, to) = if (next) w * 3 / 4 to w / 4 else w / 4 to w * 3 / 4
        device.swipe(from, h * 2 / 3, to, h * 2 / 3, 10)
    }

    private fun fields(): List<UiObject2> =
        device.findObjects(By.clazz("android.widget.EditText")).sortedWith(compareBy({ it.visibleBounds.top }, { it.visibleBounds.left }))

    /**
     * Types [text] into the text field labelled [label] and waits until the field shows it: the app takes the text
     * by another way than taps, so a tap right after (Save) could otherwise be handled first.
     */
    private fun fill(label: String, text: String) = fill({ field(label) }, text)

    /** As [fill] for the [i]th text field on screen. */
    private fun fill(i: Int, text: String) = fill({ field(i) }, text)

    private fun fill(find: () -> UiObject2, text: String) {
        // Set again if the field was redrawn (a dialog's first frames) between finding and setting it.
        waitUntil("field to fill") {
            find().text = text
            true
        }
        waitUntil("field shows \"$text\"") { find().text.orEmpty() == text }
    }

    /** The text field labelled [label], scrolled to. */
    private fun field(label: String): UiObject2 = scrollTo(By.clazz("android.widget.EditText").hasDescendant(By.text(label)))

    /** The [i]th text field on screen, in reading order. */
    private fun field(i: Int): UiObject2 = waitUntilNotNull("text field $i") { fields().getOrNull(i) }

    /** The "N kcal" figure on the quantity screen. */
    private fun kcalShown(): Int = waitFor(By.text(Pattern.compile("\\d+ kcal"))).text.substringBefore(' ').toInt()

    /** The calorie figures at the right edge of list rows. */
    private fun trailingNumbers(): List<String> = try {
        device.findObjects(By.pkg(APP).text(Pattern.compile("\\d+"))).filter {
            it.visibleBounds.right > device.displayWidth * 0.85
        }.map { it.text }
    } catch (e: StaleObjectException) {
        emptyList()
    }

    private fun find(sel: BySelector): UiObject2? = device.findObject(sel)

    /** Waits for [sel], scrolling to it if it is not on screen (see [scrollTo]). */
    private fun waitFor(sel: BySelector, timeoutMs: Long = 10_000): UiObject2 = scrollTo(sel, timeoutMs)

    /** Waits until the screen holds no [sel], also off screen (see [countAll]). */
    private fun waitAbsent(sel: BySelector) = timed("waitAbsent $sel") { waitUntil("absent: $sel") { countAll(sel) == 0 } }

    private fun waitGone(sel: BySelector, timeoutMs: Long = 10_000) = timed("waitGone $sel") {
        waitUntil("gone: $sel", timeoutMs) { device.findObject(sel) == null }
    }

    /**
     * Taps [sel] once it is there and enabled: a button that depends on what was just typed (Save) is enabled a
     * frame after the text arrives, and a tap before that is ignored. Where to tap is read in the same look that
     * finds it: a screen that redraws (the sync log) replaces its nodes, and one found a moment ago is then stale.
     */
    private fun click(sel: BySelector, last: Boolean = false) {
        if (device.findObject(sel) == null) scrollTo(sel)
        val at = waitUntilNotNull("enabled: $sel") {
            val all = device.findObjects(sel)
            (
                if (last) {
                    all.maxByOrNull {
                        it.visibleBounds.top
                    }
                } else {
                    all.minByOrNull { it.visibleBounds.top }
                }
                )?.takeIf { enabled(it) }?.visibleCenter
        }
        tapAt(at)
    }

    private fun click(o: UiObject2) = o.tap()

    /**
     * Waits until another app's screen is gone: out of the accessibility tree, and its windows without a surface.
     * A window that is closing stays on top for a moment after it has left the tree, and the system drops a
     * touch on a window under it ("untrusted touch due to occlusion").
     */
    private fun waitLeft(pkg: String) {
        waitGone(By.pkg(pkg))
        waitUntil("$pkg's windows closed") {
            shell("dumpsys window windows").split("\n  Window #").none {
                it.substringBefore('\n').contains("$pkg/") &&
                    it.contains("mHasSurface=true")
            }
        }
    }

    /**
     * Taps something in another app's screen (the system file picker) that closes that screen, and waits until
     * the screen is gone: a tap meant for NomLog while it is still closing would go nowhere.
     */
    private fun tapAndLeave(o: UiObject2) {
        val other = o.applicationPackage
        o.tap()
        waitLeft(other)
    }

    /**
     * A finger tap in the middle of this object. (A finger, because the system file picker ignores touches of an
     * unknown tool.)
     */
    private fun UiObject2.tap() = tapAt(visibleCenter)

    private fun tapAt(at: android.graphics.Point) {
        val t = android.os.SystemClock.uptimeMillis()
        val finger = arrayOf(
            android.view.MotionEvent.PointerProperties().apply {
                id = 0
                toolType =
                    android.view.MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val where = arrayOf(
            android.view.MotionEvent.PointerCoords().apply {
                x = at.x.toFloat()
                y = at.y.toFloat()
                pressure = 1f
                size =
                    1f
            },
        )
        for ((action, time) in listOf(android.view.MotionEvent.ACTION_DOWN to t, android.view.MotionEvent.ACTION_UP to t + 10)) {
            val e = android.view.MotionEvent.obtain(
                t, time, action, 1, finger, where, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            inject(e)
            e.recycle()
        }
        lastEventTime = t + 10
    }

    /**
     * Injects an input event and waits for the app to take it, but not for window animations to end, as
     * UiAutomator's own clicks do: now and then (about 1 app start in 40 on this emulator) the system never marks
     * the splash screen's exit animation as finished, and each such click then stalls for 10 s. Every tap here
     * follows a wait for the thing tapped, so there is nothing else to wait for. This variant of injectInputEvent
     * is a test API: reached by reflection, and open to instrumentation.
     */
    /** The time of the last touch event injected (see [drag]). */
    private var lastEventTime = 0L

    private fun inject(e: android.view.InputEvent) {
        assertTrue("Input event not injected: $e", INJECT.invoke(instrumentation.uiAutomation, e, true, false) as Boolean)
    }

    /** A key press, injected like [tap]. */
    private fun press(keyCode: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
            inject(android.view.KeyEvent(t, t, action, keyCode, 0))
        }
    }

    /** A button's label is its own node, always enabled; whether the button is, its parent says. */
    private fun enabled(o: UiObject2) = o.isEnabled && o.parent?.isEnabled != false

    /** Taps [sel] and waits until another app's screen (a system picker) covers NomLog. */
    private fun tapOut(sel: BySelector) {
        scrollTo(sel).tap()
        poll { if (device.findObject(By.pkg(APP)) == null) Unit else null }
            ?: throw AssertionError("Tapping $sel did not leave NomLog\n" + screenText().joinToString("\n"))
    }

    /**
     * Waits for [sel], taps it once and waits for [expect] to show. There is no second tap after a shorter wait:
     * how long the app takes to answer depends on what else the machine is doing, and a helper that gave up early
     * and tapped again made tests fail (a repeat counts as a failure) whenever the machine was busy.
     */
    private fun tapTo(sel: BySelector, expect: BySelector, scroll: Boolean = false): UiObject2 = timed("tapTo $sel -> $expect") {
        if (scroll || device.findObject(sel) == null) scrollTo(sel)
        tapAt(waitUntilNotNull("on screen: $sel") { device.findObject(sel)?.visibleCenter })
        try {
            scrollTo(expect)
        } catch (e: AssertionError) {
            throw AssertionError("Tapping $sel did not lead to $expect\n" + screenText().joinToString("\n"))
        }
    }

    /** Whether the text box with input focus has all its text selected. */
    private fun focusedFieldAllSelected(): Boolean {
        val node = instrumentation.uiAutomation.rootInActiveWindow
            ?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val length = node.text?.length ?: return false
        return length > 0 && node.textSelectionStart == 0 && node.textSelectionEnd == length
    }

    /** Whether the soft keyboard is up. (Disabling the input methods, as the setup does, does not keep it down.) */
    private fun keyboardShown(): Boolean = shell("dumpsys input_method").contains("mInputShown=true")

    /** Presses a dialog button and waits for the dialog to go. */
    private fun dismiss(button: String) {
        click(By.text(button))
        waitGone(By.text(button))
    }

    /**
     * Brings [sel] on screen, clear of the edges of the list it is in, and waits until it has stopped moving.
     * Something not on screen after 200 ms is looked for by scrolling the screen's list a page at a time (see
     * [scrollPage]): down to its end, then up to its start, and so on until the time is up. (Compose
     * leaves what is scrolled out of view out of the accessibility tree, so it cannot be found without scrolling.)
     */
    private fun scrollTo(sel: BySelector, timeoutMs: Long = 10_000): UiObject2 = timed("scrollTo $sel") {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        var down = true // the direction of the search
        var ends = 0 // ends of the list reached in this search
        var centered = false
        // Most things show within a frame or two of what brings them; give them that before scrolling.
        val calm = System.nanoTime() + 200_000_000
        var last: android.graphics.Rect? = null
        while (System.nanoTime() < deadline) {
            try {
                val o = device.findObject(sel)
                val b = o?.visibleBounds
                if (o != null && b!!.height() > 0) {
                    val list = list()
                    if (!centered && list != null && clipped(b, list.bounds)) {
                        centered = true
                        center(b, list.bounds)
                        last = null
                        continue
                    }
                    if (b == last) return@timed o
                    last = b
                } else if (System.nanoTime() > calm) {
                    last = null
                    // Down to the end, up to the start; then again, in case it was drawn meanwhile.
                    if (!scrollPage(down)) {
                        down = !down
                        if (++ends > 1) Thread.sleep(100)
                    }
                    continue
                }
            } catch (e: StaleObjectException) { /* the screen changed under us; look again */ }
            Thread.sleep(15)
        }
        throw AssertionError("Not on screen: $sel\n" + screenText().joinToString("\n"))
    }

    /** The diary scrolled to its top. */
    private fun scrollToTop() {
        while (scrollPage(false)) { /* up a page */ }
        waitFor(By.text("Remaining"))
    }

    /** The list a screen scrolls in: the largest node of the active window that scrolls up or down, and its bounds. */
    private class ScrollList(val node: android.view.accessibility.AccessibilityNodeInfo, val bounds: android.graphics.Rect)

    private fun list(): ScrollList? {
        val vertical = setOf(android.R.id.accessibilityActionScrollDown, android.R.id.accessibilityActionScrollUp)
        var best: ScrollList? = null
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            if (n.isScrollable && n.actionList.any { it.id in vertical }) {
                val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                if (best.let { it == null || r.width() * r.height() > it.bounds.width() * it.bounds.height() }) best = ScrollList(n, r)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        instrumentation.uiAutomation.rootInActiveWindow?.let { walk(it) }
        return best
    }

    /**
     * What the screen shows once it has changed from [before] and then held still for two looks in a row (or, if
     * it does not change within a second, what it shows then).
     */
    private fun settled(before: List<Pair<String, android.graphics.Rect>>): List<Pair<String, android.graphics.Rect>> {
        var last = poll(1_000) { shown().takeIf { it != before } } ?: return shown()
        while (true) {
            Thread.sleep(15)
            val now = shown()
            if (now == last) return now
            last = now
        }
    }

    /** Waits until the screen has not changed for 300 ms (a search's database matches have shown), for up to 5 s. */
    private fun quiet() {
        val deadline = System.nanoTime() + 5_000_000_000
        var last = shown()
        var since = System.nanoTime()
        while (System.nanoTime() < deadline && System.nanoTime() - since < 300_000_000) {
            Thread.sleep(15)
            val now = shown()
            if (now != last) {
                last = now
                since = System.nanoTime()
            }
        }
    }

    /** What the screen shows, to tell when a scroll has taken effect. */
    private fun shown(): List<Pair<String, android.graphics.Rect>> {
        val out = mutableListOf<Pair<String, android.graphics.Rect>>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo) {
            val t = n.text ?: n.contentDescription
            if (t != null) out += t.toString() to android.graphics.Rect().also { n.getBoundsInScreen(it) }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it) }
        }
        instrumentation.uiAutomation.rootInActiveWindow?.let { walk(it) }
        return out
    }

    /**
     * Scrolls the screen's list a page down or up, by its accessibility action, and waits until the screen has
     * changed. Returns false when there is no list, or it is already at that end.
     */
    private fun scrollPage(down: Boolean): Boolean {
        val list = list() ?: return false
        val before = shown()
        val action = if (down) android.R.id.accessibilityActionScrollDown else android.R.id.accessibilityActionScrollUp
        if (!list.node.performAction(action)) return false
        // The scroll shows a frame later.
        settled(before)
        return true
    }

    /**
     * How many of [sel] the screen holds, also off screen: its list is scrolled to the top, then down to its end
     * half a list at a time. A match counts once, where it shows whole; matches outside the list (in a top bar)
     * count as seen at the top.
     */
    private fun countAll(sel: BySelector): Int {
        while (scrollPage(false)) { /* up a page */ }
        val list = list() ?: return device.findObjects(sel).size
        val b = list.bounds
        val inList = mutableListOf<Int>() // tops of matches in the list, in the list's own coordinates
        var outside = -1
        var offset = 0
        fun add(r: android.graphics.Rect) {
            val top = r.top + offset
            if (inList.none { kotlin.math.abs(it - top) <= 2 }) inList += top
        }
        while (true) {
            val here = device.findObjects(sel).map { it.visibleBounds }.filter { it.height() > 0 }
            if (outside < 0) outside = here.count { !android.graphics.Rect.intersects(it, b) }
            // What touches the list's top is whole at the list's start, and what touches its bottom at its end.
            val atBottom = mutableListOf<android.graphics.Rect>()
            for (r in here) {
                if (!android.graphics.Rect.intersects(r, b)) continue
                val top = r.top <= b.top + 1
                val bottom = r.bottom >= b.bottom - 1
                if (top && bottom) {
                    continue
                } else if (top) {
                    if (offset == 0) add(r)
                } else if (bottom) {
                    atBottom += r
                } else {
                    add(r)
                }
            }
            val shift = scrollBy(b.height() / 2)
            if (shift <= 0) {
                atBottom.forEach { add(it) }
                break
            }
            offset += shift
        }
        Log.i(TAG, "countAll $sel: $outside outside the list, in it at $inList")
        return outside + inList.size
    }

    /** Drags the list up by about [px]; returns by how much the screen moved, as texts on it say (0 at the end). */
    private fun scrollBy(px: Int): Int {
        val b = list()?.bounds ?: return 0
        val slop = android.view.ViewConfiguration.get(instrumentation.targetContext).scaledTouchSlop
        val before = shown()
        val from = b.bottom - 2
        drag(b.centerX(), from, (from - px - slop).coerceAtLeast(b.top + 1))
        val after = settled(before)

        // How far the texts that show once, inside the list, both times moved.
        fun once(l: List<Pair<String, android.graphics.Rect>>) =
            l.filter { (_, r) -> android.graphics.Rect.intersects(r, b) }.groupBy { it.first }.filterValues { it.size == 1 }
                .mapValues { it.value[0].second.top }
        val a = once(before)
        val c = once(after)
        return a.keys.intersect(c.keys).map { a[it]!! - c[it]!! }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0
    }

    /** Whether [b] is cut off by, or touches, the top or bottom of the list's [list] bounds. */
    private fun clipped(b: android.graphics.Rect, list: android.graphics.Rect) =
        b.top < list.bottom && b.bottom > list.top && (b.top <= list.top + 1 || b.bottom >= list.bottom - 1)

    /**
     * Drags the list so that [b] moves to its middle. The finger rests at the end before it lifts, so the list
     * does not fling on. The drag's first touch-slop of movement does not scroll, so it goes that much further.
     */
    private fun center(b: android.graphics.Rect, list: android.graphics.Rect) {
        val slop = android.view.ViewConfiguration.get(instrumentation.targetContext).scaledTouchSlop
        val delta = b.centerY() - list.centerY()
        if (delta == 0) return
        val distance = delta + if (delta > 0) slop else -slop
        // Start where the drag stays inside the list.
        val x = list.centerX()
        val from = (list.centerY() + distance / 2).coerceIn(list.top + 1, list.bottom - 1)
        val to = (from - distance).coerceIn(list.top + 1, list.bottom - 1)
        val before = shown()
        drag(x, from, to)
        settled(before)
    }

    /** A finger drag from ([x], [from]) to ([x], [to]), held still at the end so that it has no speed when it lifts. */
    private fun drag(x: Int, from: Int, to: Int) {
        val steps = 10
        // The events are dated in the past, so the drag takes no time to make. Its first may not be dated before
        // the last event of the gesture before it, which the system would refuse; if need be, wait for that.
        val span = 150L
        var t0 = android.os.SystemClock.uptimeMillis()
        if (t0 - span <= lastEventTime) {
            Thread.sleep(lastEventTime + span + 1 - t0)
            t0 = android.os.SystemClock.uptimeMillis()
        }
        val start = t0 - span
        val finger = arrayOf(
            android.view.MotionEvent.PointerProperties().apply {
                id = 0
                toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
            },
        )
        fun event(action: Int, time: Long, y: Int) {
            val where = arrayOf(
                android.view.MotionEvent.PointerCoords().apply {
                    this.x = x.toFloat()
                    this.y = y.toFloat()
                    pressure = 1f
                    size = 1f
                },
            )
            val e = android.view.MotionEvent.obtain(
                start, time, action, 1, finger, where, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            inject(e)
            e.recycle()
        }
        event(android.view.MotionEvent.ACTION_DOWN, start, from)
        for (i in 1..steps) event(android.view.MotionEvent.ACTION_MOVE, start + i * 10, from + (to - from) * i / steps)
        // Still for 50 ms (in the events' times) before lifting.
        event(android.view.MotionEvent.ACTION_MOVE, t0, to)
        event(android.view.MotionEvent.ACTION_UP, t0, to)
        lastEventTime = t0
    }

    private fun screenText(): List<String> {
        val out = ByteArrayOutputStream()
        device.dumpWindowHierarchy(out)
        return Regex("""<node [^>]*>""").findAll(out.toString()).mapNotNull { n ->
            Regex("""(text|content-desc)="([^"]+)"""").findAll(n.value).joinToString(" ") { "${it.groupValues[1]}=${it.groupValues[2]}" }
                .takeIf { it.isNotEmpty() }
        }.toList()
    }

    // ---- Health Connect, as a fitness app would use it

    private val health get() = HealthConnectClient.getOrCreate(instrumentation.context)

    /** Writes (or, given [id], updates) a running session with its calories. Returns the session's record id. */
    private fun writeSession(title: String, start: Instant, end: Instant, kcal: Double, id: String? = null): String = runBlocking {
        val zone = ZoneId.systemDefault().rules.getOffset(start)
        // Total calories, as Strava writes them (no active-calorie records).
        if (id != null) health.deleteRecords(TotalCaloriesBurnedRecord::class, TimeRangeFilter.between(start, end))
        health.insertRecords(listOf(TotalCaloriesBurnedRecord(start, zone, end, zone, Energy.kilocalories(kcal), Metadata.manualEntry())))
        if (id == null) {
            health.insertRecords(
                listOf(
                    ExerciseSessionRecord(
                        start,
                        zone,
                        end,
                        zone,
                        Metadata.manualEntry(),
                        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                        title,
                    ),
                ),
            ).recordIdsList.single()
        } else {
            health.updateRecords(
                listOf(
                    ExerciseSessionRecord(
                        start,
                        zone,
                        end,
                        zone,
                        Metadata.manualEntryWithId(id),
                        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                        title,
                        "calories corrected",
                    ),
                ),
            )
            id
        }
    }

    private fun writeSteps(start: Instant, end: Instant, count: Long) = runBlocking {
        val zone = ZoneId.systemDefault().rules.getOffset(start)
        health.insertRecords(listOf(StepsRecord(start, zone, end, zone, count, Metadata.manualEntry())))
    }

    private fun deleteOwnHealthRecords() = timed("deleteOwnHealthRecords") { deleteOwnHealthRecords0() }
    private fun deleteOwnHealthRecords0() = runBlocking {
        val recent = TimeRangeFilter.after(Instant.now().minus(Duration.ofDays(3)))
        health.deleteRecords(ExerciseSessionRecord::class, recent)
        health.deleteRecords(TotalCaloriesBurnedRecord::class, recent)
        health.deleteRecords(StepsRecord::class, recent)
        health.deleteRecords(WeightRecord::class, recent)
    }

    private fun writeWeight(at: Instant, kg: Double) = runBlocking {
        health.insertRecords(
            listOf(WeightRecord(at, ZoneId.systemDefault().rules.getOffset(at), Mass.kilograms(kg), Metadata.manualEntry())),
        )
    }

    companion object {
        private const val TAG = "NomLogUiTest"

        // The locally built app, which both build types the tests run on (debug, debugRelease) are.
        private const val APP = "org.fischman.nomlog.local"
        private const val ACTIVITY = "$APP/org.fischman.nomlog.MainActivity"
        private const val BACKUP = "nomlog-local-backup.json"
        private const val BACKUP_DIR = "/sdcard/Documents/NomLog"
        private const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
        private val INJECT = android.app.UiAutomation::class.java.getMethod(
            "injectInputEvent",
            android.view.InputEvent::class.java,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        private val OLD_TASK = Regex("Task\\{[^}]*:${Regex.escape(APP)}[ }]")
        private val MEALS = listOf("Breakfast", "Lunch", "Dinner", "Snacks")
        private val ANIMATION_SCALES = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
        private var imes = emptyList<String>()

        fun <T> timed(what: String, f: () -> T): T {
            val t = System.nanoTime()
            try {
                return f()
            } finally {
                Log.i(TAG, "${(System.nanoTime() - t) / 1_000_000} ms  $what")
            }
        }
        private fun shell(cmd: String): String = timed("shell $cmd") {
            val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }
        }

        private val downloads get() = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI

        /** Puts a file in Downloads through the media store, so that the system file picker lists it at once. */
        private fun writeDownload(name: String, text: String) {
            val resolver = InstrumentationRegistry.getInstrumentation().context.contentResolver
            val uri = resolver.insert(
                downloads,
                android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                },
            )!!
            resolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        }

        private fun <T : Any> poll(timeoutMs: Long = 10_000, f: () -> T?): T? {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            while (true) {
                try {
                    f()?.let { return it }
                } catch (e: StaleObjectException) { /* the screen changed under us; look again */ }
                if (System.nanoTime() > deadline) return null
                Thread.sleep(15)
            }
        }

        private fun waitUntil(what: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
            assertNotNull("Timed out waiting for: $what", poll(timeoutMs) { if (condition()) Unit else null })
        }

        private fun <T : Any> waitUntilNotNull(what: String, f: () -> T?): T =
            poll { f() } ?: throw AssertionError("Timed out waiting for: $what")

        /** The device's automatic-time setting before the suite, to put back after it. */
        private var autoTime = ""

        @BeforeClass
        @JvmStatic
        fun prepareDevice() {
            val pkg = InstrumentationRegistry.getInstrumentation().context.packageName
            for (p in listOf(
                "WRITE_EXERCISE",
                "WRITE_TOTAL_CALORIES_BURNED",
                "WRITE_STEPS",
                "WRITE_WEIGHT",
            )) {
                shell("pm grant $pkg android.permission.health.$p")
            }
            // The soft keyboard would cover the lower half of the screen; text is set without it.
            imes = shell("ime list -s").lines().filter { it.isNotBlank() }
            for (i in imes) shell("ime disable $i")
            // No animations: a tap on a dialog or menu that is still animating in can be lost.
            for (k in ANIMATION_SCALES) shell("settings put global $k 0")
            // The clock at noon today: tests that put records some minutes in the past (SyncedRun) or look at "today"
            // would otherwise fail near midnight, when those minutes are on another day. The suite takes minutes, not
            // hours. The date stays today's, as web searches and Health Connect's limits on old data need.
            autoTime = shell("settings get global auto_time").trim()
            shell("settings put global auto_time 0")
            val noon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            shell("cmd alarm set-time $noon")
            waitUntil("clock at noon") { System.currentTimeMillis() >= noon }
            // The arguments "size" (WxH) and "density" (dpi) set the display (emulator only); without them the tests
            // use the device's own, and scroll to what is not on screen.
            val args = InstrumentationRegistry.getArguments()
            val size = args.getString("size")
            args.getString("density")?.let { shell("wm density $it") }
            if (size != null) {
                shell("wm size $size")
                val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                waitUntil("display $size") { "${device.displayWidth}x${device.displayHeight}" == size }
            }
        }

        @AfterClass
        @JvmStatic
        fun restoreDevice() {
            for (i in imes) shell("ime enable $i")
            for (k in ANIMATION_SCALES) shell("settings put global $k 1")
            // Automatic time back on sets the clock right again.
            shell("settings put global auto_time ${autoTime.ifEmpty { "1" }}")
            shell("wm size reset")
            shell("wm density reset")
        }
    }
}
