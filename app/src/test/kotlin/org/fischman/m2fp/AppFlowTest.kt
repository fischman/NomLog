package org.fischman.m2fp

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Drives the real activity through the main flows, to catch crashes and wiring mistakes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp-xhdpi") // tall, so lazy lists show everything
class AppFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = rule.activity.application as App
    private val today = LocalDate.now()

    @Before
    fun setUp() = installFixtureFoodDb(app)

    private fun waitForText(text: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun logFoodFromDatabaseThenEditAndCopy() {
        rule.onNodeWithText("Breakfast").assertIsDisplayed()
        rule.onAllNodesWithText("Add food")[1].performClick() // Lunch
        rule.onNodeWithText("Add to Lunch, Today").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("chob yog")
        waitForText("Greek Yogurt")
        rule.onNodeWithText("Greek Yogurt").performClick()
        rule.onNodeWithText("110 kcal").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextReplacement("2")
        rule.onNodeWithText("220 kcal").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()

        // Back in the diary.
        val e = app.userDb.entries(today).single()
        assertEquals(1, e.meal)
        assertEquals(2.0, e.servings, 0.0)
        rule.onNodeWithText("Greek Yogurt").assertIsDisplayed()
        rule.onNodeWithText("Chobani · 2 × 1 container (150 g)").assertIsDisplayed()

        // Edit the entry by weight.
        rule.onNodeWithText("Greek Yogurt").performClick()
        rule.onNodeWithText("g").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("75")
        rule.onNodeWithText("55 kcal").assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertEquals(0.5, app.userDb.entries(today).single().servings, 1e-9)
        rule.onNodeWithText("Chobani · 75 g").assertIsDisplayed()

        // The food is now a recent: the search screen lists it before anything is typed.
        rule.onAllNodesWithText("Add food")[0].performClick()
        rule.onNodeWithText("Recent").assertIsDisplayed()
        rule.onNodeWithText("Greek Yogurt").performClick()
        rule.onNodeWithText("Save").performClick()
        assertEquals(listOf(0, 1), app.userDb.entries(today).map { it.meal })

        // Copy lunch to tomorrow's dinner.
        rule.onAllNodesWithText("⋮")[1].performClick()
        rule.onNodeWithText("Copy to…").performClick()
        rule.onAllNodesWithText("›").onLast().performClick() // the dialog's, not the top bar's
        rule.onAllNodesWithText("Dinner").onLast().performClick()
        rule.onNodeWithText("Copy").performClick()
        assertEquals(listOf(2), app.userDb.entries(today.plusDays(1)).map { it.meal })

        // A saved meal shows up in search and logs its foods. (The name prompt is a dialog with a text field,
        // which never goes idle under Robolectric, so the meal is saved directly.)
        app.userDb.saveMealAs("Yog lunch", today, 1)
        app.changed()
        rule.onAllNodesWithText("Add food")[3].performScrollTo().performClick()
        rule.onNodeWithText("Saved meals").assertIsDisplayed()
        rule.onNodeWithText("Yog lunch").performClick()
        assertEquals(listOf(0, 1, 3), app.userDb.entries(today).map { it.meal })
    }

    @Test
    fun customFoodAndExercise() {
        rule.onAllNodesWithText("Add food")[0].performClick()
        rule.onNodeWithText("New food").performClick()
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Homemade soup")
        rule.onNode(hasSetTextAction() and hasText("Calories")).performTextInput("180")
        rule.onNode(hasSetTextAction() and hasText("Sodium")).performTextInput("600")
        rule.onNode(hasSetTextAction() and hasText("Saturated fat")).performScrollTo().performTextInput("3")
        rule.onNode(hasSetTextAction() and hasText("Cholesterol")).performScrollTo().performTextInput("15")
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Homemade soup").performClick()
        rule.onNodeWithText("Save").performClick()
        assertEquals(180.0, app.userDb.entries(today).single().nutrients.kcal, 0.0)
        rule.onNodeWithText("600 / 2300 mg").assertIsDisplayed()
        // Saturated fat limit: 10% of 2000 kcal, at 9 kcal/g.
        rule.onNodeWithText("3 / 22 g").assertIsDisplayed()
        rule.onNodeWithText("15 / 300 mg").assertIsDisplayed()

        rule.onNodeWithText("Add exercise").performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Volleyball")
        rule.onNode(hasSetTextAction() and hasText("Minutes")).performTextInput("90")
        rule.onNode(hasSetTextAction() and hasText("Calories")).performTextInput("400")
        rule.onNodeWithText("Save").performClick()
        assertEquals(400.0, app.userDb.exercises(today).single().kcal, 0.0)
        // Exercise extends the budget: 2000 + 400 - 180.
        rule.onNodeWithText("2220").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun weekAndSettings() {
        app.userDb.addEntry(today, 0, Food(name = "Oats", servingDesc = "1 cup", per = Nutrients(300.0, 54.0, 6.0, 10.0, 5.0)), 1.0, false)
        app.changed()
        rule.onNodeWithText("Week").performClick()
        // Two tables: macros, then kinds of fat.
        rule.onAllNodesWithText("Total")[0].assertIsDisplayed()
        rule.onAllNodesWithText("Average")[0].assertIsDisplayed()
        rule.onNodeWithText("Sat fat").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("300").fetchSemanticsNodes().let { assert(it.isNotEmpty()) }

        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Goals").assertIsDisplayed()
        rule.onNode(hasSetTextAction() and hasText("Daily net calories")).performTextReplacement("1800")
        rule.onNodeWithText("Save goals (from today)").performClick()
        assertEquals(1800.0, app.userDb.goalFor(today).kcal, 0.0)

        rule.onNodeWithText("Exercise multipliers").performScrollTo().performClick()
        rule.onNode(hasSetTextAction() and hasText("Activity type")).performTextInput("Running")
        rule.onNode(hasSetTextAction() and hasText("Factor, e.g. 0.5")).performTextInput("0.5")
        rule.onNodeWithText("Add").performClick()
        assertEquals(listOf(Multiplier("type", "Running", 0.5)), app.userDb.multipliers())
        rule.onNodeWithText("←").performClick()

        rule.onNodeWithText("My foods").performScrollTo().performClick()
        rule.onNodeWithText("No custom foods yet.").assertIsDisplayed()
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithText("Saved meals").performScrollTo().performClick()
        rule.onNodeWithText("←").performClick()
        rule.onNodeWithText("About").performScrollTo().performClick()
        rule.onNodeWithText("Food data").assertIsDisplayed()
    }
}
