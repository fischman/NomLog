package org.fischman.m2fp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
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
import org.fischman.m2fp.ui.ScanScreen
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
    data class Scan(val date: LocalDate, val meal: Int) : Screen
    data class FoodEdit(val food: Food?, val barcode: Long? = null) : Screen
    /** Quantity of [food] for a new diary entry in ([date], [meal]), or for the existing entry [entryId]. */
    data class Quantity(val food: Food, val servings: Double, val inUnits: Boolean, val entryId: Long?, val date: LocalDate, val meal: Int) : Screen
    data class ExerciseEdit(val exercise: Exercise) : Screen
}

/** A back stack. The bottom entry is one of the three tabs. */
class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Diary)
    val current get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun tab(s: Screen) { stack.clear(); stack.add(s) }
    /** Back to the tab at the bottom of the stack. */
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        // Pick up a food database pushed, or a backup file changed, while the app was in the background.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (!app.foodDb.available) app.foodDb.open()
                app.checkBackup()
            }
        }
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)) {
                Root(app)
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
private fun Root(app: App) {
    val nav = remember { Nav() }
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
        // Above the tab bar.
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
    }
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
        is Screen.Scan -> ScanScreen(app, nav, s.date, s.meal)
        is Screen.FoodEdit -> FoodEditScreen(app, nav, s.food, s.barcode)
        is Screen.Quantity -> QuantityScreen(app, nav, s)
        is Screen.ExerciseEdit -> ExerciseScreen(app, nav, s.exercise)
    }
}
