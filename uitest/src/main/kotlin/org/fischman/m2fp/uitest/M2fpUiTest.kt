package org.fischman.m2fp.uitest

import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

/**
 * Drives m2fp through its UI on a device, against the real food database: searching and logging foods, custom
 * foods, saved meals, copying, exercise, goals, the weekly view, Health Connect sync, and export/import.
 *
 * Every test starts from cleared app data, so they run in any order (see ShuffledOrder).
 * The food database must be staged on the device first: .headless-local/ui-test.sh does that.
 */
@RunWith(ShuffledOrder::class)
class M2fpUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val today = LocalDate.now()

    /** On failure, logs what was on screen; Gradle keeps each test's logcat. */
    @get:Rule
    val dumpOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) {
            Log.e(TAG, "Screen at failure of ${description.methodName}:")
            for (line in screenText()) Log.e(TAG, "  $line")
        }
    }

    @Before
    fun setUp() {
        // UiAutomator otherwise waits for the UI to be quiet before every lookup; waitFor() polls instead.
        Configurator.getInstance().apply { waitForIdleTimeout = 0; waitForSelectorTimeout = 0 }
        assumeTrue("Food database not staged at $STAGED_DB; run .headless-local/ui-test.sh", shell("ls $STAGED_DB").trim() == STAGED_DB)
        shell("rm -f /sdcard/Download/m2fp-*.json")
        shell("rm -rf $BACKUP_DIR")
        deleteOwnHealthRecords()
        resetApp(withFoodDb = true)
    }

    /** Typing a few letters finds foods in the database; one is logged, edited by weight, and deleted. */
    @Test
    fun searchesTheFoodDatabaseAndLogsAFood() {
        addFoodTo("Lunch")
        // A result's name: not the search box (which also says "cheerios"), nor a "brand · serving" line.
        val cheerios = By.clazz("android.widget.TextView").text(Pattern.compile("[^·]*Cheerios[^·]*", Pattern.CASE_INSENSITIVE))
        val started = System.nanoTime()
        field(0).text = "cheerios"
        waitFor(cheerios)
        Log.i(TAG, "search 'cheerios' showed results after ${(System.nanoTime() - started) / 1_000_000} ms")
        waitFor(By.text("Food database"))

        // A number narrows the list to foods showing that calorie figure.
        field(0).text = "cheerios 140"
        waitFor(By.text("140"))
        poll { trailingNumbers().takeIf { it.isNotEmpty() && it.all { n -> n == "140" } } }
            ?: throw AssertionError("Expected only 140 kcal results, got ${trailingNumbers()}\n" + screenText().joinToString("\n"))

        field(0).text = "cheerios"
        val name = waitFor(cheerios).text
        tapTo(By.text(name), By.text("Add to Lunch"))
        val perServing = kcalShown()
        field(0).text = "2"
        waitUntil("kcal doubles") { kcalShown() in (perServing * 2 - 1)..(perServing * 2 + 1) }
        click(By.text("Save"))

        // Back in the diary, with the entry under Lunch and in the summary.
        waitFor(By.text("Remaining"))
        waitFor(By.text(name))
        val eaten = perServing * 2
        waitFor(By.text(Pattern.compile("−${eaten - 1}|−$eaten|−${eaten + 1}")))

        // Edit: by weight when the food has a serving size; then delete.
        tapTo(By.text(name), By.text("Edit entry"))
        find(By.text("g"))?.let { g ->
            g.click()
            field(0).text = "10"
            waitUntil("kcal for 10 g") { kcalShown() in 1 until perServing }
        }
        click(By.text("Delete"))
        waitFor(By.text("Remaining"))
        waitGone(By.text(name))
        waitFor(By.text("−0"))

        // The deletion can be taken back.
        click(By.text("Undo"))
        waitFor(By.text(name))
        waitGone(By.text("−0"))
    }

    /** A custom food is created and logged; the meal is saved, copied to another day, and logged again as a saved meal. */
    @Test
    fun customFoodSavedMealAndCopy() {
        addFoodTo("Breakfast")
        click(By.text("New food"))
        waitFor(By.text("Per serving:"))
        // Fields in order: name, brand, serving, serving size, calories, carbs, fat, protein, sodium.
        field(0).text = "Test soup"
        field(4).text = "180"
        field(5).text = "20"
        field(8).text = "600"
        click(By.text("Save"))

        // It is listed before anything is typed.
        waitFor(By.text("Add to Breakfast, Today"))
        tapTo(By.text("Test soup"), By.text("180 kcal"))
        click(By.text("Save"))
        waitFor(By.text("600 / 2300 mg"))

        menu("Breakfast", "Save as meal…")
        field(0).text = "Soup combo"
        click(By.text("OK"))
        waitFor(By.text(Pattern.compile("Saved meal.*Soup combo.*")))

        menu("Breakfast", "Copy to…")
        waitFor(By.text("Copy"))
        // The dialog's own "next day" arrow is the lower of the two on screen.
        device.findObjects(By.text("›")).maxBy { it.visibleBounds.top }.click()
        waitFor(By.text("Tomorrow"))
        click(By.text("Dinner"), last = true)
        click(By.text("Copy"))
        waitFor(By.text(Pattern.compile("Copied 1 to Dinner, Tomorrow")))

        click(By.text("›"))
        waitFor(By.text("Tomorrow"))
        waitFor(By.text("Test soup"))
        assertEquals(1, device.findObjects(By.text("Test soup")).size)

        // The saved meal is offered in search and logs its foods.
        addFoodTo("Lunch")
        waitFor(By.text("Saved meals"))
        click(By.text("Soup combo"))
        waitFor(By.text("Remaining"))
        waitUntil("two entries") { device.findObjects(By.text("Test soup")).size == 2 }
        waitFor(By.text("−360"))

        // Copy from yesterday, seen from the day after tomorrow.
        click(By.text("›"))
        waitGone(By.text("Test soup"))
        menu("Lunch", "Copy from yesterday")
        waitFor(By.text("Test soup"))
    }

    /** Manual exercise extends the budget; a goal change shows in the diary; the weekly view totals the week. */
    @Test
    fun exerciseGoalsAndWeek() {
        tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
        waitUntil("exercise form") { fields().size == 3 }
        field(0).text = "Volleyball"
        field(1).text = "90"
        field(2).text = "400"
        click(By.text("Save"))
        scrollTo(By.text("Volleyball"))
        scrollToTop()
        waitFor(By.text("+400"))
        waitFor(By.text("2400")) // remaining: 2000 goal + 400 exercise
        waitFor(By.text("0 / 300 g")) // carbs target follows the extended budget: 2400 × 50% / 4

        click(By.text("Settings"))
        waitFor(By.text("Goals"))
        field(0).text = "1800"
        click(By.text("Save goals (from today)"))
        tapTo(By.text("Diary"), By.text("1800"))
        waitFor(By.text("2200"))

        click(By.text("Week"))
        waitFor(By.text("Total"))
        waitFor(By.text("Average"))
        // Net calories for today: no food, 400 burned.
        waitFor(By.text("-400"))
        click(By.text(today.format(DateTimeFormatter.ofPattern("EEE d"))))
        waitFor(By.text("Remaining"))
    }

    /**
     * A session another app wrote to Health Connect appears in the diary with its calories; a multiplier scales it;
     * a later change at the source to an entry the user edited asks which to keep; deleting it at the source removes it.
     */
    @Test
    fun syncsExerciseFromHealthConnect() {
        for (p in listOf("READ_EXERCISE", "READ_ACTIVE_CALORIES_BURNED", "READ_TOTAL_CALORIES_BURNED")) {
            shell("pm grant $APP android.permission.health.$p")
        }
        val end = Instant.now().minus(Duration.ofMinutes(5))
        val start = end.minus(Duration.ofMinutes(30))
        // Just after midnight the session belongs to yesterday's diary.
        val yesterday = start.atZone(ZoneId.systemDefault()).toLocalDate() != today
        fun relaunchOnSessionDay() {
            relaunch()
            if (yesterday) tapTo(By.text("‹"), By.text("Yesterday"))
        }
        val id = writeSession("Uitest run", start, end, 321.0)
        relaunchOnSessionDay()
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("321"))
        waitFor(By.text(Pattern.compile("30 min · ${Pattern.quote(instrumentation.context.packageName)}")))

        // Halve running.
        click(By.text("Settings"))
        scrollTo(By.text("Exercise multipliers")).click()
        waitFor(By.text("Add rule"))
        click(By.text("Running")) // suggested from the synced entry's type
        fields().last().text = "0.5"
        click(By.text("Add"))
        waitFor(By.text("type: Running"))
        device.pressBack()
        click(By.text("Diary"))
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("161")) // 321 × 0.5, rounded
        scrollToTop()
        waitFor(By.text("+161"))

        // The user corrects the entry; then the source changes it too.
        tapTo(By.text("Uitest run"), By.text("Edit exercise"), scroll = true)
        field(2).text = "300"
        click(By.text("Save"))
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("150"))
        writeSession("Uitest run", start, end, 500.0, id)
        relaunchOnSessionDay()
        tapTo(By.text("Health Connect has different values. Tap to choose."),
            By.text(Pattern.compile("Health Connect now reports: Uitest run, .* min, 500 kcal")), scroll = true)
        click(By.text("Use synced"))
        scrollTo(By.text("Uitest run"))
        waitFor(By.text("250"))

        deleteOwnHealthRecords()
        relaunchOnSessionDay()
        waitFor(By.text("Remaining"))
        scrollTo(By.text("Add exercise"))
        waitGone(By.text("Uitest run"))
    }

    /** Export writes a file through the system file picker; importing it with Replace brings deleted data back. */
    @Test
    fun exportsAndImportsThroughTheFilePicker() {
        tapTo(By.text("Add exercise"), By.clazz("android.widget.EditText"), scroll = true)
        waitUntil("exercise form") { fields().size == 3 }
        field(0).text = "Exported walk"
        field(2).text = "123"
        click(By.text("Save"))
        scrollTo(By.text("Exported walk"))

        click(By.text("Settings"))
        tapOut(By.text("Export"))
        // The system picker, with the suggested file name filled in.
        click(waitFor(By.text(Pattern.compile("(?i)save")).clickable(true), 20_000))
        waitFor(By.text("Exported"))
        dismiss("OK")
        assertTrue(shell("ls /sdcard/Download/").contains("m2fp-$today.json"))

        // Delete the exercise, then bring it back.
        click(By.text("Diary"))
        tapTo(By.text("Exported walk"), By.text("Edit exercise"), scroll = true)
        click(By.text("Delete"))
        waitFor(By.text("+0"))

        click(By.text("Settings"))
        tapOut(By.text("Import"))
        click(waitFor(By.text(Pattern.compile("m2fp-$today.*json")), 20_000))
        waitFor(By.text("Merge"))
        tapTo(By.text("Replace"), By.text(Pattern.compile("Imported .*1 exercise.*")))
        dismiss("OK")
        click(By.text("Diary"))
        scrollTo(By.text("Exported walk"))
        waitFor(By.text("123"))
    }

    /** Without the food database the diary still works and search says what to do; a pushed database is picked up. */
    @Test
    fun reportsAMissingFoodDatabaseAndPicksOneUp() {
        resetApp(withFoodDb = false)
        addFoodTo("Snacks")
        field(0).text = "apple"
        waitFor(By.text(Pattern.compile("Food database not found.*")))
        stageFoodDb()
        field(0).text = "apple juice"
        waitFor(By.text(Pattern.compile("(?i).*apple.*juice.*")).clazz("android.widget.TextView"))
        assertNull(find(By.text(Pattern.compile("Food database not found.*"))))
    }

    /**
     * The camera reads a product barcode and the food it belongs to is logged. Runs only on an emulator whose
     * virtual camera has been pointed at the test barcode: SCAN=1 .headless-local/ui-test.sh does that.
     */
    @Test
    fun scansABarcode() {
        assumeTrue("No barcode in front of the camera", InstrumentationRegistry.getArguments().getString("barcode") == "1")
        shell("pm grant $APP android.permission.CAMERA")
        addFoodTo("Breakfast")
        click(By.text("Scan barcode"))
        waitFor(By.text("Point the camera at the barcode."))
        // The barcode on uitest/assets/barcode-016000119451.png.
        waitFor(By.text("Add to Breakfast"), 60_000)
        waitFor(By.text("Cheerios Cereal Singlepak"))
        click(By.text("Save"))
        waitFor(By.text("Remaining"))
        waitFor(By.text("Cheerios Cereal Singlepak"))
    }

    /** The backup file is offered, written when the app is left, and brought back after the app's data is lost. */
    @Test
    fun backupFileBringsDataBack() {
        resetApp(withFoodDb = true, fileAccess = false)
        tapTo(By.text("Allow backup file"), By.text(Pattern.compile("(?i).*all files.*")))
        allowFileAccess(true)
        device.pressBack()
        waitFor(By.text("Remaining"))
        waitGone(By.text("Allow backup file"))

        addFoodTo("Dinner")
        field(0).text = "cheerios"
        val name = waitFor(By.clazz("android.widget.TextView").text(Pattern.compile("[^·]*Cheerios[^·]*", Pattern.CASE_INSENSITIVE))).text
        tapTo(By.text(name), By.text("Add to Dinner"))
        click(By.text("Save"))
        waitFor(By.text(name))
        device.pressHome()
        waitUntil("backup file written") { shell("ls $BACKUP_DIR").contains("m2fp-backup.json") }
        assertTrue(shell("cat $BACKUP_DIR/m2fp-backup.json").contains(name))

        // What a reinstall leaves: no app data, and the file.
        resetApp(withFoodDb = false)
        waitFor(By.text(Pattern.compile("Restored data from .*")))
        scrollTo(By.text(name))
    }

    // ---- driving the app

    private fun resetApp(withFoodDb: Boolean, fileAccess: Boolean = true) {
        shell("am force-stop $APP")
        shell("pm clear $APP")
        allowFileAccess(fileAccess)
        launch()
        if (withFoodDb) {
            // The app has now created its files directory; put the database there and start over.
            stageFoodDb()
            relaunch()
        }
    }

    /** "All files access", which the user would grant in system settings. */
    private fun allowFileAccess(allow: Boolean) {
        shell("appops set $APP MANAGE_EXTERNAL_STORAGE ${if (allow) "allow" else "default"}")
    }

    private fun stageFoodDb() {
        shell("cp $STAGED_DB /sdcard/Android/data/$APP/files/foods.sqlite")
    }

    private fun launch() {
        shell("am start -W -n $APP/.MainActivity")
        waitFor(By.text("Remaining"), 20_000)
    }

    private fun relaunch() {
        shell("am force-stop $APP")
        launch()
    }

    /** Opens the food search for a meal of the day shown. */
    private fun addFoodTo(meal: String) {
        val header = scrollTo(By.text(meal))
        // The meal's own "Add food" is the first one below its header.
        val add = waitUntilNotNull("Add food under $meal") {
            device.findObjects(By.text("Add food")).filter { it.visibleBounds.top > header.visibleBounds.top }
                .minByOrNull { it.visibleBounds.top }
        }
        add.click()
        if (poll(2_500) { device.findObject(By.text(Pattern.compile("Add to $meal, .*"))) } == null) {
            // The tap was lost to a list still laying out; the button has not moved.
            device.click(add.visibleCenter.x, add.visibleCenter.y)
            waitFor(By.text(Pattern.compile("Add to $meal, .*")))
        }
    }

    /** Picks an item from a diary section's ⋮ menu. */
    private fun menu(section: String, item: String) {
        val header = scrollTo(By.text(section))
        device.findObjects(By.text("⋮")).minBy { kotlin.math.abs(it.visibleBounds.centerY() - header.visibleBounds.centerY()) }.click()
        click(waitFor(By.text(item)))
    }

    private fun fields(): List<UiObject2> =
        device.findObjects(By.clazz("android.widget.EditText")).sortedWith(compareBy({ it.visibleBounds.top }, { it.visibleBounds.left }))

    /** The [i]th text field on screen, in reading order. */
    private fun field(i: Int): UiObject2 = waitUntilNotNull("text field $i") { fields().getOrNull(i) }

    /** The "N kcal" figure on the quantity screen. */
    private fun kcalShown(): Int =
        waitFor(By.text(Pattern.compile("\\d+ kcal"))).text.substringBefore(' ').toInt()

    /** The calorie figures at the right edge of list rows. */
    private fun trailingNumbers(): List<String> = try {
        device.findObjects(By.pkg(APP).text(Pattern.compile("\\d+"))).filter { it.visibleBounds.right > device.displayWidth * 0.85 }.map { it.text }
    } catch (e: StaleObjectException) {
        emptyList()
    }

    private fun find(sel: BySelector): UiObject2? = device.findObject(sel)

    private fun waitFor(sel: BySelector, timeoutMs: Long = 10_000): UiObject2 =
        poll(timeoutMs) { device.findObject(sel) } ?: throw AssertionError("Not on screen: $sel\n" + screenText().joinToString("\n"))

    private fun waitGone(sel: BySelector, timeoutMs: Long = 10_000) =
        waitUntil("gone: $sel", timeoutMs) { device.findObject(sel) == null }

    private fun click(sel: BySelector, last: Boolean = false) {
        waitFor(sel)
        val all = device.findObjects(sel)
        (if (last) all.maxBy { it.visibleBounds.top } else all.minBy { it.visibleBounds.top }).click()
    }

    private fun click(o: UiObject2) = o.click()

    /** Scrolls to [sel] and taps it until another app's screen (a system picker) covers m2fp. */
    private fun tapOut(sel: BySelector) {
        repeat(3) {
            scrollTo(sel).click()
            if (poll(3_000) { if (device.findObject(By.pkg(APP)) == null) Unit else null } != null) return
        }
        throw AssertionError("Tapping $sel did not leave m2fp\n" + screenText().joinToString("\n"))
    }

    /**
     * Taps [sel] and waits for [expect] to show, tapping again if nothing came of it: a tap on a list that is
     * still laying out, or on a dialog that is still animating in, can be lost.
     */
    private fun tapTo(sel: BySelector, expect: BySelector, scroll: Boolean = false): UiObject2 {
        repeat(4) {
            (if (scroll) scrollTo(sel) else device.findObject(sel))?.let { try { it.click() } catch (e: StaleObjectException) { } }
            poll(2_500) { device.findObject(expect) }?.let { return it }
        }
        throw AssertionError("Tapping $sel did not lead to $expect\n" + screenText().joinToString("\n"))
    }

    /** Presses a dialog button until the dialog is gone (a tap during its entry animation can be lost). */
    private fun dismiss(button: String) = waitUntil("dialog closed by $button") {
        device.findObject(By.text(button))?.click()
        device.findObject(By.text(button)) == null
    }

    /** Scrolls the screen's list down until [sel] is on screen, clear of the bottom bar, and has stopped moving. */
    private fun scrollTo(sel: BySelector): UiObject2 {
        val h = device.displayHeight
        val w = device.displayWidth
        fun settled(): UiObject2? {
            var last: android.graphics.Rect? = null
            return poll(3_000) {
                val o = device.findObject(sel) ?: return@poll null
                val b = o.visibleBounds
                if (b == last) o else { last = b; null }
            }
        }
        repeat(12) {
            settled()?.takeIf { it.visibleBounds.bottom < h * 0.85 && it.visibleBounds.height() > 0 }?.let { return it }
            device.swipe(w / 2, (h * 0.7).toInt(), w / 2, (h * 0.4).toInt(), 12)
        }
        throw AssertionError("Not found by scrolling: $sel\n" + screenText().joinToString("\n"))
    }

    private fun scrollToTop() {
        val h = device.displayHeight
        val w = device.displayWidth
        repeat(6) {
            if (device.findObject(By.text("Remaining")) != null) return
            device.swipe(w / 2, (h * 0.35).toInt(), w / 2, (h * 0.8).toInt(), 8)
        }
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
        if (id != null) health.deleteRecords(ActiveCaloriesBurnedRecord::class, TimeRangeFilter.between(start, end))
        health.insertRecords(listOf(ActiveCaloriesBurnedRecord(start, zone, end, zone, Energy.kilocalories(kcal), Metadata.manualEntry())))
        if (id == null) {
            health.insertRecords(listOf(ExerciseSessionRecord(start, zone, end, zone, Metadata.manualEntry(),
                ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, title))).recordIdsList.single()
        } else {
            health.updateRecords(listOf(ExerciseSessionRecord(start, zone, end, zone, Metadata.manualEntryWithId(id),
                ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, title, "calories corrected")))
            id
        }
    }

    private fun deleteOwnHealthRecords() = runBlocking {
        val recent = TimeRangeFilter.after(Instant.now().minus(Duration.ofDays(3)))
        health.deleteRecords(ExerciseSessionRecord::class, recent)
        health.deleteRecords(ActiveCaloriesBurnedRecord::class, recent)
    }

    companion object {
        private const val TAG = "M2fpUiTest"
        private const val APP = "org.fischman.m2fp"
        private const val BACKUP_DIR = "/sdcard/Documents/m2fp"
        private const val STAGED_DB = "/data/local/tmp/m2fp-foods.sqlite"
        private var imes = emptyList<String>()

        private fun shell(cmd: String): String {
            val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
            return android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }
        }

        private fun <T : Any> poll(timeoutMs: Long = 10_000, f: () -> T?): T? {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            while (true) {
                try { f()?.let { return it } } catch (e: StaleObjectException) { /* the screen changed under us; look again */ }
                if (System.nanoTime() > deadline) return null
                Thread.sleep(50)
            }
        }

        private fun waitUntil(what: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
            assertNotNull("Timed out waiting for: $what", poll(timeoutMs) { if (condition()) Unit else null })
        }

        private fun <T : Any> waitUntilNotNull(what: String, f: () -> T?): T =
            poll { f() } ?: throw AssertionError("Timed out waiting for: $what")

        @BeforeClass
        @JvmStatic
        fun prepareDevice() {
            val pkg = InstrumentationRegistry.getInstrumentation().context.packageName
            for (p in listOf("WRITE_EXERCISE", "WRITE_ACTIVE_CALORIES_BURNED")) shell("pm grant $pkg android.permission.health.$p")
            // The soft keyboard would cover the lower half of the screen; text is set without it.
            imes = shell("ime list -s").lines().filter { it.isNotBlank() }
            for (i in imes) shell("ime disable $i")
        }

        @AfterClass
        @JvmStatic
        fun restoreDevice() {
            for (i in imes) shell("ime enable $i")
        }
    }
}
