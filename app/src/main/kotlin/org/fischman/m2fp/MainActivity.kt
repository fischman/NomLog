package org.fischman.m2fp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fischman.m2fp.ui.AboutScreen
import org.fischman.m2fp.ui.CustomFoodsScreen
import org.fischman.m2fp.ui.DayNutrientsScreen
import org.fischman.m2fp.ui.DiaryScreen
import org.fischman.m2fp.ui.DebugSyncScreen
import org.fischman.m2fp.ui.ExerciseScreen
import org.fischman.m2fp.ui.FoodEditScreen
import org.fischman.m2fp.ui.MultipliersScreen
import org.fischman.m2fp.ui.QuantityScreen
import org.fischman.m2fp.ui.SavedMealsScreen
import org.fischman.m2fp.ui.SearchScreen
import org.fischman.m2fp.ui.SettingsScreen
import org.fischman.m2fp.ui.WeekScreen
import java.time.LocalDate

sealed interface Screen {
    data object Diary : Screen
    data object Week : Screen
    data object Settings : Screen
    data object About : Screen
    data object CustomFoods : Screen
    data object SavedMeals : Screen
    data object Multipliers : Screen
    data object DebugSync : Screen
    /** Every nutrient's total for the diary's day. */
    data object DayNutrients : Screen
    data class Search(val date: LocalDate, val meal: Int) : Screen
    /** A new food opened from a meal's search ([date], [meal]) is also logged there when saved. */
    data class FoodEdit(val food: Food?, val barcode: Long? = null, val date: LocalDate? = null, val meal: Int? = null) : Screen
    /** Quantity of [food] for a new diary entry in ([date], [meal]), or for the existing entry [entryId]. */
    data class Quantity(val food: Food, val servings: Double, val unit: Int, val entryId: Long?, val date: LocalDate, val meal: Int) : Screen
    data class ExerciseEdit(val exercise: Exercise) : Screen
}

/** A back stack. The bottom entry is the diary. */
class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Diary)
    val current get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    /** Back to the diary. */
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

/** The launcher shortcut's intent action: ask what to log, then open its "add" screen for today. */
const val ACTION_LOG = "org.fischman.m2fp.LOG"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Launchers start a shortcut in a cleared task, so it always arrives here. Not again when Android
        // recreates the activity.
        val asksWhatToLog = savedInstanceState == null && intent?.action == ACTION_LOG
        enableEdgeToEdge()
        val app = application as App
        // Sync exercise on open and every minute while the app is in front.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    app.health.sync()
                    delay(60_000)
                }
            }
        }
        // Pick up a backup file changed while the app was in the background.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { app.checkBackup() }
        }
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) {
                Root(app, asksWhatToLog)
            }
        }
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
    if (asking) LogDialog({ asking = false }) { screen ->
        asking = false
        app.day = LocalDate.now()
        nav.home()
        nav.push(screen(app.day))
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
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Log to") },
        text = {
            Column {
                MEALS.forEachIndexed { i, name -> LogChoice(name) { onPick { Screen.Search(it, i) } } }
                LogChoice("Exercise") { onPick { Screen.ExerciseEdit(Exercise(date = it, name = "", kcal = 0.0)) } }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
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
        Screen.SavedMeals -> SavedMealsScreen(app, nav)
        Screen.Multipliers -> MultipliersScreen(app, nav)
        Screen.DebugSync -> DebugSyncScreen(app, nav)
        Screen.DayNutrients -> DayNutrientsScreen(app, nav)
        is Screen.Search -> SearchScreen(app, nav, s.date, s.meal)
        is Screen.FoodEdit -> FoodEditScreen(app, nav, s)
        is Screen.Quantity -> QuantityScreen(app, nav, s)
        is Screen.ExerciseEdit -> ExerciseScreen(app, nav, s.exercise)
    }
}
