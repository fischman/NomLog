package org.fischman.nomlog

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Renders the main screens, light and dark, to app/build/screenshots/, for looking at layouts without a device. Pixel 8-like size.
 * A tool more than a test, and slow (about 13 s for both themes, 6 s of it starting Robolectric and the first Compose
 * screen): it runs only with `./gradlew :app:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = rule.activity.application as App

    private var prefix = ""

    private fun shot(name: String) {
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$prefix$name.png").outputStream().use {
            rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun light() = screens()

    @Test
    @Config(qualifiers = "w412dp-h915dp-night-420dpi")
    fun dark() {
        prefix = "dark-"
        screens()
    }

    private fun screens() {
        val fixture = File(app.cacheDir, FoodDb.NAME)
        fixture.outputStream().use { out -> javaClass.getResourceAsStream("/foods.sqlite")!!.use { it.copyTo(out) } }
        app.foodDb = FoodDb(app, fixture)
        val today = LocalDate.now()
        val db = app.userDb
        fun food(q: String) = app.foodDb.search(q).first()
        db.addEntry(today, 0, food("cheerios"), 1.0)
        db.addEntry(today, 0, food("banana"), 1.2, IN_WEIGHT)
        db.addEntry(today, 1, food("chob"), 2.0)
        db.addEntry(today, 1, food("cola"), 1.0)
        db.addEntry(today.minusDays(1), 2, food("yoplait"), 3.0)
        db.saveMealAs("Usual breakfast", today, 0)
        db.saveExercise(
            Exercise(
                date = today, name = "Morning Run", minutes = 42.0, kcal = 480.0, source = "com.strava", type = "Running",
                hcId = "x", startMs = 1000, endMs = 2000,
            ),
        )
        db.saveExercise(Exercise(date = today, name = "Volleyball", minutes = 90.0, kcal = 400.0))
        db.setMultiplier(Multiplier("type", "Running", 0.5))
        app.changed()
        rule.waitForIdle()
        shot("1-diary")
        rule.onNodeWithText("All nutrients").performClick()
        shot("8-all-nutrients")
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithText("Cheerios Cereal").performClick()
        shot("9-entry-with-nutrients")
        rule.onNodeWithText("←").performClick()
        rule.onAllNodesWithText("Add food")[0].performClick()
        shot("2-search-recent")
        rule.onNode(hasSetTextAction()).performTextInput("yo")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Food database").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        shot("3-search-typed")
        rule.onNodeWithText("Yogurt, strawberry").performClick()
        shot("4-quantity")
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithText("New food").performClick()
        shot("5-new-food")
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithText("←").performClick()
        // The week opens from the diary's summary, Settings from its menu.
        rule.onNodeWithText("Remaining").performClick()
        shot("6-week")
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.onNodeWithText("Settings").performClick()
        shot("7-settings")
    }
}
