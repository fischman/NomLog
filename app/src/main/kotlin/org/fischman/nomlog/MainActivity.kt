package org.fischman.nomlog

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.fischman.nomlog.ui.AboutScreen
import org.fischman.nomlog.ui.CustomFoodsScreen
import org.fischman.nomlog.ui.CustomRecipesScreen
import org.fischman.nomlog.ui.DayNutrientsScreen
import org.fischman.nomlog.ui.DebugSyncScreen
import org.fischman.nomlog.ui.DiaryScreen
import org.fischman.nomlog.ui.ExerciseScreen
import org.fischman.nomlog.ui.FoodEditScreen
import org.fischman.nomlog.ui.MealQuantityScreen
import org.fischman.nomlog.ui.MultipliersScreen
import org.fischman.nomlog.ui.QuantityScreen
import org.fischman.nomlog.ui.RecipeDraft
import org.fischman.nomlog.ui.RecipeScreen
import org.fischman.nomlog.ui.SavedMealsScreen
import org.fischman.nomlog.ui.SearchScreen
import org.fischman.nomlog.ui.SettingsScreen
import org.fischman.nomlog.ui.StepsScreen
import org.fischman.nomlog.ui.WeekScreen
import java.time.LocalDate

sealed interface Screen {
    data object Diary : Screen
    data object Week : Screen
    data object Settings : Screen
    data object About : Screen
    data object CustomFoods : Screen
    data object CustomRecipes : Screen
    data object SavedMeals : Screen
    data object Multipliers : Screen
    data object Steps : Screen
    data object DebugSync : Screen

    /** Every nutrient's total for the diary's day. */
    data object DayNutrients : Screen

    /** Picks a food for a meal, or, with [recipe], an ingredient for that recipe. */
    data class Search(val initialDate: LocalDate, val initialMeal: Int, val recipe: RecipeDraft? = null) : Screen {
        /** Where foods are logged to: the title's meal and day, which the user can change (SearchScreen). */
        var date by mutableStateOf(initialDate)
        var meal by mutableStateOf(initialMeal)

        /** The order of the rows before anything is typed, kept while this screen is open (SearchScreen). */
        var recentOrder: List<String> = emptyList()
    }

    /**
     * A new food opened from a meal's search ([date], [meal]) is also logged there when saved. With [photograph], the
     * camera opens at once, for photos of its package.
     */
    data class FoodEdit(
        val food: Food?,
        val barcode: Long? = null,
        val date: LocalDate? = null,
        val meal: Int? = null,
        val photograph: Boolean = false,
    ) : Screen

    /**
     * Quantity of [food] for a new diary entry in ([date], [meal]), or for the existing entry [entryId]. With [recipe],
     * for a new ingredient of it instead, or for its ingredient number [item].
     */
    data class Quantity(
        val food: Food,
        val servings: Double,
        val unit: Int,
        val entryId: Long?,
        val date: LocalDate,
        val meal: Int,
        val recipe: RecipeDraft? = null,
        val item: Int? = null,
    ) : Screen

    /** How many servings of [savedMeal] (each the whole meal) to log to ([date], [meal]). */
    data class MealQuantity(val savedMeal: UserDb.SavedMeal, val date: LocalDate, val meal: Int) : Screen

    data class RecipeEdit(val draft: RecipeDraft) : Screen
    data class ExerciseEdit(val exercise: Exercise) : Screen
}

/** A back stack. The bottom entry is the diary. */
class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Diary)
    val current get() = stack.last()
    fun push(s: Screen) {
        stack.add(s)
    }
    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Back to the diary. */
    fun home() {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
}

/** The launcher shortcut's intent action: ask what to log, then open its "add" screen for today. */
const val ACTION_LOG = "org.fischman.nomlog.LOG"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Launchers start a shortcut in a cleared task, so it always arrives here. Not again when Android
        // recreates the activity.
        val asksWhatToLog = savedInstanceState == null && intent?.action == ACTION_LOG
        enableEdgeToEdge()
        publishShortcut()
        val app = application as App
        // Each time the app comes to the front: pick up a backup file changed while it was in the background, and
        // sync exercise.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.checkBackup()
                app.health.sync()
            }
        }
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) {
                // A food database that cannot be used is a packaging error: only say so, and close.
                val foodDbError = app.foodDb.error
                // A backup file from a newer NomLog: only say so, and close (see Backup.tooNew).
                val tooNew = app.tooNew
                if (foodDbError != null) {
                    AlertDialog(
                        onDismissRequest = { finishAndRemoveTask() },
                        confirmButton = { TextButton(onClick = { finishAndRemoveTask() }) { Text("Close") } },
                        title = { Text("Broken app") },
                        text = { Text("$foodDbError\n\nThis build of NomLog cannot run.") },
                    )
                } else if (tooNew != null) {
                    AlertDialog(
                        onDismissRequest = { finishAndRemoveTask() },
                        confirmButton = { TextButton(onClick = { finishAndRemoveTask() }) { Text("Close") } },
                        title = { Text("Newer data") },
                        text = { Text(tooNew) },
                    )
                } else {
                    Root(app, asksWhatToLog)
                }
            }
        }
    }

    /**
     * The launcher shortcut, listed on a long press of the app icon, from where it can be dragged to the home screen.
     * Made here rather than in a shortcuts XML file, which would have to name the package, and so could not serve
     * the local builds (org.fischman.nomlog.local) too.
     */
    private fun publishShortcut() {
        val shortcut = ShortcutInfoCompat.Builder(this, "log")
            .setShortLabel(getString(R.string.log_shortcut_short))
            .setLongLabel(getString(R.string.log_shortcut_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_log))
            .setIntent(Intent(ACTION_LOG, null, this, MainActivity::class.java))
            .build()
        ShortcutManagerCompat.setDynamicShortcuts(this, listOf(shortcut))
    }

    override fun onStop() {
        super.onStop()
        val app = application as App
        Thread { app.writeBackup() }.start()
    }
}

@Composable
private fun Root(app: App, asksWhatToLog: Boolean) {
    val nav = remember { Nav() }
    var asking by remember { mutableStateOf(asksWhatToLog) }
    if (asking) {
        LogDialog({ asking = false }) { screen ->
            asking = false
            app.day = LocalDate.now()
            nav.home()
            nav.push(screen(app.day))
        }
    }
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }
    val snack = remember { SnackbarHostState() }
    val undo = app.undo
    LaunchedEffect(undo) {
        if (undo == null) return@LaunchedEffect
        if (snack.showSnackbar(undo.message, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            undo.restore()
            app.changed()
        }
        if (app.undo === undo) app.undo = null
    }
    Box {
        Screens(app, nav)
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
    }
}

/** Asks which meal, or exercise, to log to; [onPick] gets the "add" screen for a day. */
@Composable
private fun LogDialog(onDismiss: () -> Unit, onPick: ((LocalDate) -> Screen) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log to") },
        text = {
            Column {
                MEALS.forEachIndexed { i, name -> LogChoice(name) { onPick { Screen.Search(it, i) } } }
                LogChoice("Exercise") { onPick { Screen.ExerciseEdit(Exercise(date = it, name = "", kcal = 0.0)) } }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LogChoice(name: String, onClick: () -> Unit) {
    Text(name, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Screens(app: App, nav: Nav) {
    when (val s = nav.current) {
        Screen.Diary -> DiaryScreen(app, nav)
        Screen.Week -> WeekScreen(app, nav)
        Screen.Settings -> SettingsScreen(app, nav)
        Screen.About -> AboutScreen(nav)
        Screen.CustomFoods -> CustomFoodsScreen(app, nav)
        Screen.CustomRecipes -> CustomRecipesScreen(app, nav)
        Screen.SavedMeals -> SavedMealsScreen(app, nav)
        Screen.Multipliers -> MultipliersScreen(app, nav)
        Screen.Steps -> StepsScreen(app, nav)
        Screen.DebugSync -> DebugSyncScreen(app, nav)
        Screen.DayNutrients -> DayNutrientsScreen(app, nav)
        is Screen.Search -> SearchScreen(app, nav, s)
        is Screen.FoodEdit -> FoodEditScreen(app, nav, s)
        is Screen.Quantity -> QuantityScreen(app, nav, s)
        is Screen.MealQuantity -> MealQuantityScreen(app, nav, s)
        is Screen.ExerciseEdit -> ExerciseScreen(app, nav, s.exercise)
        is Screen.RecipeEdit -> RecipeScreen(app, nav, s.draft)
    }
}
