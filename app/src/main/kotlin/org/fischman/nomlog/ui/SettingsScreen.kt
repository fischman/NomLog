package org.fischman.nomlog.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.launch
import org.fischman.nomlog.App
import org.fischman.nomlog.ExportImport
import org.fischman.nomlog.Goal
import org.fischman.nomlog.Multiplier
import org.fischman.nomlog.Nav
import org.fischman.nomlog.R
import org.fischman.nomlog.STEPS_FREE
import org.fischman.nomlog.STEPS_RATE
import org.fischman.nomlog.STEPS_SOURCE
import org.fischman.nomlog.Screen
import org.fischman.nomlog.Undo
import org.fischman.nomlog.UserDb
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.stepsKcal
import org.fischman.nomlog.stepsKcalPerThousand
import org.fischman.nomlog.toNumber
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun SettingsScreen(app: App, nav: Nav) {
    val context = LocalContext.current
    val version = app.dataVersion.intValue
    var message by remember { mutableStateOf<String?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            message = try {
                context.contentResolver.openOutputStream(uri)!!.use { it.write(ExportImport.export(app.userDb).toByteArray()) }
                "Exported"
            } catch (e: Exception) {
                "Export failed: ${e.message}"
            }
        }
    }
    val pickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> importUri = uri }
    val grant = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        app.scope.launch { app.health.sync() }
    }

    importUri?.let { uri ->
        fun run(replace: Boolean) {
            message = try {
                val json = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                // Replace can be undone: the data before it goes back, Health Connect token included.
                val before = if (replace) ExportImport.export(app.userDb) else null
                val token = app.userDb.setting("hc_token")
                ExportImport.import(app.userDb, json, replace).also {
                    app.changed()
                    if (before != null) {
                        app.undo = Undo("Replaced all data") {
                            ExportImport.import(app.userDb, before, replace = true)
                            app.userDb.setSetting("hc_token", token)
                        }
                    }
                }
            } catch (e: Exception) {
                "Import failed: ${e.message}"
            }
            importUri = null
        }
        AlertDialog(
            onDismissRequest = { importUri = null },
            title = { Text("Import") },
            text = { Text("Merge adds what is missing and keeps existing data. Replace deletes all current data first.") },
            confirmButton = { TextButton(onClick = { run(false) }) { Text("Merge") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { run(true) }) { Text("Replace", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { importUri = null }) { Text("Cancel") }
                }
            },
        )
    }
    message?.let { m ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(m) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }

    val pickBackupFolder = backupFolderPicker(app)
    Scaffold(topBar = { TopBar("Settings", onBack = { nav.pop() }, actions = { AppMenu(nav) }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState())) {
            SectionTitle("Goals")
            GoalEditor(app, version)
            HorizontalDivider()

            SectionTitle("Week ends on")
            WeekEndPicker(app)
            HorizontalDivider()

            SectionTitle("Exercise sync (Health Connect)")
            Text(app.syncState, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = app.health.available(), onClick = {
                    grant.launch(app.health.permissions)
                }) { Text("Grant access") }
                OutlinedButton(onClick = { app.scope.launch { app.health.sync() } }) { Text("Sync now") }
            }
            ListRow(
                "Steps",
                app.userDb.setting(STEPS_RATE)?.let { "$it kcal per 1000 steps" } ?: "Not counted",
                "›",
            ) { nav.push(Screen.Steps) }
            ListRow("Exercise multipliers", "Scale burned calories by activity name, source or type", "›") { nav.push(Screen.Multipliers) }
            HorizontalDivider()

            SectionTitle("Foods")
            ListRow("Custom foods", "", "›") { nav.push(Screen.CustomFoods) }
            ListRow("Custom recipes", "", "›") { nav.push(Screen.CustomRecipes) }
            ListRow("Saved meals", "", "›") { nav.push(Screen.SavedMeals) }
            Text(foodDbLine(app), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()

            SectionTitle("Data")
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { export.launch("nomlog-${LocalDate.now()}.json") }) { Text("Export") }
                OutlinedButton(onClick = { pickImport.launch(arrayOf("application/json", "*/*")) }) { Text("Import") }
            }
            Text(
                app.backupFolderName?.let {
                    "Local copy folder: $it. A copy of all data (${org.fischman.nomlog.Backup.NAME}) is written there when the app " +
                        "is left; it survives an uninstall and is restored when it is newer than the data here. After a reinstall, " +
                        "choose the same folder again."
                }
                    ?: "Local copy folder: none. A copy of all data can be kept in a folder you choose, such as Documents/NomLog, " +
                    "where it survives an uninstall.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            app.backupNote?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
            OutlinedButton(onClick = pickBackupFolder, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(if (app.backupFolderName == null) "Choose local copy folder" else "Change local copy folder")
            }
        }
    }
}

private fun foodDbLine(app: App): String = if (app.foodDb.available) "Food database: ${app.foodDb.count} foods" else app.foodDb.error ?: ""

@Composable
private fun GoalEditor(app: App, version: Int) {
    val goal = remember(version) { app.userDb.goalFor(LocalDate.now()) }
    var kcal by remember(goal) { mutableStateOf(fmt(goal.kcal)) }
    var carb by remember(goal) { mutableStateOf(fmt(goal.carbPct)) }
    var fat by remember(goal) { mutableStateOf(fmt(goal.fatPct)) }
    var protein by remember(goal) { mutableStateOf(fmt(goal.proteinPct)) }
    var sodium by remember(goal) { mutableStateOf(fmt(goal.sodiumMg)) }
    var sat by remember(goal) { mutableStateOf(fmt(goal.satFatPct)) }
    var chol by remember(goal) { mutableStateOf(fmt(goal.cholesterolMg)) }
    val edited = listOf(kcal, carb, fat, protein, sodium, sat, chol).map { it.toNumber() }
    fun goal() = Goal(edited[0]!!, edited[1]!!, edited[2]!!, edited[3]!!, edited[4]!!, edited[5]!!, edited[6]!!)
    val sum = edited.subList(1, 4).sumOf { it ?: 0.0 }
    val valid = edited.all { it != null && it >= 0 } && kotlin.math.abs(sum - 100) < 0.01 && (edited[0] ?: 0.0) > 0
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Daily net calories", kcal, { kcal = it }, Modifier.fillMaxWidth(), suffix = "kcal")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Carbs", carb, { carb = it }, Modifier.weight(1f), suffix = "%")
            NumberField("Fat", fat, { fat = it }, Modifier.weight(1f), suffix = "%")
            NumberField("Protein", protein, { protein = it }, Modifier.weight(1f), suffix = "%")
        }
        NumberField("Sodium limit", sodium, { sodium = it }, Modifier.fillMaxWidth(), suffix = "mg")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Saturated fat limit", sat, { sat = it }, Modifier.weight(1f), suffix = "% of kcal")
            NumberField("Cholesterol limit", chol, { chol = it }, Modifier.weight(1f), suffix = "mg")
        }
        if (valid) {
            val t = goal().targets()
            Text(
                "Carbs ${fmt0(
                    t.carb,
                )}g · Fat ${fmt0(t.fat)}g (saturated ${fmt0(t.satFat)}g) · Protein ${fmt0(t.protein)}g before exercise",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text(
                "Percentages must add up to 100 (now ${fmt(sum)}).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(enabled = valid && goal() != goal, onClick = {
            app.userDb.setGoal(goal(), LocalDate.now())
            app.changed()
        }, modifier = Modifier.padding(bottom = 8.dp)) { Text("Save goals (from today)") }
    }
}

@Composable
private fun WeekEndPicker(app: App) {
    var open by remember { mutableStateOf(false) }
    val current = app.weekEndDay
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedButton(onClick = { open = true }) { Text(current.getDisplayName(TextStyle.FULL, Locale.getDefault())) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (d in DayOfWeek.entries) {
                DropdownMenuItem(
                    text = { Text(d.getDisplayName(TextStyle.FULL, Locale.getDefault())) },
                    onClick = {
                        app.weekEndDay = d
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
fun CustomFoodsScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val foods = remember(version) {
        val recipes = app.userDb.recipeIds()
        app.userDb.recentFoods("", app.foodDb.serving, 1000, customOnly = true).filter { it.id !in recipes }
    }
    Scaffold(topBar = {
        TopBar("Custom foods", onBack = { nav.pop() }, actions = {
            TextButton(onClick = { nav.push(Screen.FoodEdit(null)) }) { Text("New") }
        })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (foods.isEmpty()) item { Text("No custom foods yet.", Modifier.padding(16.dp)) }
            items(foods, key = { it.id }) { f -> FoodRow(f) { nav.push(Screen.FoodEdit(f)) } }
        }
    }
}

/** The user's recipes (see [RecipeScreen]). */
@Composable
fun CustomRecipesScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val recipes = remember(version) {
        val ids = app.userDb.recipeIds()
        app.userDb.recentFoods("", app.foodDb.serving, 1000, customOnly = true).filter { it.id in ids }
    }
    Scaffold(topBar = {
        TopBar("Custom recipes", onBack = { nav.pop() }, actions = {
            TextButton(onClick = { nav.push(Screen.RecipeEdit(RecipeDraft(null))) }) { Text("New") }
        })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (recipes.isEmpty()) item { Text("No recipes yet.", Modifier.padding(16.dp)) }
            items(recipes, key = { it.id }) { f ->
                FoodRow(f) { app.userDb.recipe(f.id)?.let { nav.push(Screen.RecipeEdit(RecipeDraft(it))) } }
            }
        }
    }
}

@Composable
fun SavedMealsScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val meals = remember(version) { app.userDb.savedMeals() }
    var selected by remember { mutableStateOf<UserDb.SavedMeal?>(null) }
    var renaming by remember { mutableStateOf<UserDb.SavedMeal?>(null) }
    selected?.let { m ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(m.name) },
            text = {
                Text(
                    m.items.joinToString("\n") { "${it.food.name}: ${it.quantityText}" } +
                        "\n\n${fmt0(m.nutrients.kcal)} kcal · ${macroLine(m.nutrients)}\n${fatLine(m.nutrients)}",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = m
                    selected = null
                }) { Text("Rename") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        app.deleted(m.name, app.userDb.deleteSavedMeal(m.id))
                        selected = null
                    }) { Text("Delete") }
                    TextButton(onClick = { selected = null }) { Text("Close") }
                }
            },
        )
    }
    renaming?.let { m ->
        TextPromptDialog("Rename meal", "Meal name", m.name, { renaming = null }) {
            app.userDb.renameSavedMeal(m.id, it)
            app.changed()
        }
    }
    Scaffold(topBar = { TopBar("Saved meals", onBack = { nav.pop() }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (meals.isEmpty()) {
                item {
                    Text("No saved meals yet. In the diary, use a meal's ⋮ menu → Save as meal.", Modifier.padding(16.dp))
                }
            }
            items(meals, key = { it.id }) { m ->
                ListRow(m.name, m.items.joinToString { it.food.name }, fmt0(m.nutrients.kcal)) {
                    selected =
                        m
                }
            }
        }
    }
}

/** Rules that scale burned calories. A rule on an activity's name wins over its source, which wins over its type. */
@Composable
fun MultipliersScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val rules = remember(version) { app.userDb.multipliers() }
    // Values seen in the diary, offered as suggestions.
    val seen = remember(version) { app.userDb.exercises(LocalDate.now().minusDays(90), LocalDate.now().plusDays(1)) }
    var kind by remember { mutableStateOf("type") }
    var key by remember { mutableStateOf("") }
    var factor by remember { mutableStateOf("") }
    val f = factor.toNumber()
    val suggestions = seen.map {
        when (kind) {
            "name" -> it.name
            "source" -> it.source
            else -> it.type
        }
    }
        .filter { it.isNotEmpty() }.distinct().sorted()
    Scaffold(topBar = { TopBar("Exercise multipliers", onBack = { nav.pop() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState())) {
            Text(
                "Burned calories are multiplied by the factor of the first matching rule: name, then source, then type. " +
                    "No rule means × 1.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            for (r in rules) {
                ListRow("${r.kind}: ${r.key}", "tap to remove", "× ${fmt(r.factor)}") {
                    app.deleted("multiplier for ${r.key}", app.userDb.deleteMultiplier(r))
                }
            }
            HorizontalDivider()
            SectionTitle("Add rule")
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in listOf("name", "source", "type")) FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k) })
            }
            SelectingField(
                "Activity $kind",
                key,
                { key = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                clearable = true,
            )
            for (s in suggestions.take(12)) TextButton(onClick = { key = s }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(s) }
            NumberField(
                "Factor, e.g. 0.5",
                factor,
                { factor = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                clearable = true,
            )
            Button(enabled = key.isNotBlank() && f != null && f >= 0, modifier = Modifier.padding(16.dp), onClick = {
                app.userDb.setMultiplier(Multiplier(kind, key.trim(), f!!))
                app.changed()
                key = ""
                factor = ""
            }) { Text("Add") }
        }
    }
}

const val SOURCE_URL = "https://github.com/fischman/NomLog"

@Composable
fun AboutScreen(nav: Nav) {
    val context = LocalContext.current
    Scaffold(topBar = { TopBar("About", onBack = { nav.pop() }, actions = { AppMenu(nav) }) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Text(
                "A personal food and exercise diary. Version ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}.",
            )
            // Opens in the browser.
            Text(
                buildAnnotatedString {
                    append("Source code: ")
                    withLink(LinkAnnotation.Url(SOURCE_URL, TextLinkStyles(SpanStyle(MaterialTheme.colorScheme.primary)))) {
                        append(SOURCE_URL)
                    }
                },
            )
            Text("Food data", style = MaterialTheme.typography.titleMedium)
            Text(
                "Contains information from Open Food Facts (openfoodfacts.org), which is made available here under the " +
                    "Open Database License (ODbL, opendatacommons.org/licenses/odbl/1-0). Individual contents are under the " +
                    "Database Contents License. © Open Food Facts contributors.",
            )
            Text(
                "U.S. Department of Agriculture, Agricultural Research Service. FoodData Central (fdc.nal.usda.gov). " +
                    "Public domain, published under CC0 1.0.",
            )
            Text(
                "The food database in this app merges the two, keeps US products, drops foods with no calories and " +
                    "collapses duplicates (fooddb in the source). As a database derived from Open Food Facts it is " +
                    "under the ODbL too. Values can be wrong; check the label.",
            )
            Text("Exercise data", style = MaterialTheme.typography.titleMedium)
            Text(
                "Activities and their MET values: Herrmann SD, Willis EA, Ainsworth BE, et al. 2024 Adult Compendium of " +
                    "Physical Activities: A third update of the energy costs of human activities. Journal of Sport and " +
                    "Health Science, 2024;13(1):6–12. pacompendium.com. Calories are worked out from them as (MET − 1) × " +
                    "weight in kg × hours: the calories above resting.",
            )
            Text("Guidelines", style = MaterialTheme.typography.titleMedium)
            Text(
                "Default sodium and saturated fat limits: Dietary Guidelines for Americans, 2020–2025 (sodium less than " +
                    "2,300 mg per day; saturated fat less than 10 percent of calories per day).",
            )
            Text("Default cholesterol limit: the FDA Daily Value, 300 mg. The Dietary Guidelines give no number for it.")
            Text(
                "Trans, polyunsaturated and monounsaturated fat are shown without a target. Many foods do not list " +
                    "them, or cholesterol, so those totals can be undercounts.",
            )
            Text("Software", style = MaterialTheme.typography.titleMedium)
            Text(
                "Jetpack Compose and AndroidX Health Connect client (Apache License 2.0). Barcode scanning by the " +
                    "Google code scanner in Google Play services. The food database is decompressed with zstd " +
                    "(© Meta Platforms, Inc. and affiliates, BSD License).",
            )
            Text(
                "Icons (all but the camera): Material Design icons by Google (github.com/google/material-design-icons), " +
                    "under the Apache License 2.0 (apache.org/licenses/LICENSE-2.0).",
            )
        }
    }
}

/**
 * Counting steps as exercise (see HealthSync.syncSteps). Only the calorie rate is kept: the weight and step length
 * that can work it out are not.
 */
@Composable
fun StepsScreen(app: App, nav: Nav) {
    val db = app.userDb
    var rate by remember { mutableStateOf(db.setting(STEPS_RATE) ?: "") }
    var free by remember { mutableStateOf(db.setting(STEPS_FREE) ?: "") }
    var granted by remember { mutableStateOf<Boolean?>(null) }
    val grant = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        granted = app.health.stepsPermission in it
    }
    LaunchedEffect(Unit) {
        granted = app.health.available() &&
            try {
                app.health.stepsPermission in HealthConnectClient.getOrCreate(app).permissionController.getGrantedPermissions()
            } catch (e: Exception) {
                false
            }
    }
    var weight by remember { mutableStateOf("") }
    var pounds by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf("") }
    var inches by remember { mutableStateOf(false) }
    val r = if (rate.isBlank()) 0.0 else rate.toNumber()
    val f = if (free.isBlank()) 0.0 else free.toNumber()
    val small = MaterialTheme.typography.bodySmall
    val pad = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    Scaffold(topBar = { TopBar("Steps", onBack = { nav.pop() }) }) { p ->
        Column(Modifier.fillMaxSize().padding(p).imePadding().verticalScroll(rememberScrollState())) {
            Text(
                "Steps from Health Connect make one exercise entry a day, \"Steps\". Steps taken during an exercise session " +
                    "that sync brings in are left out: the session's calories count instead. Of steps that several apps " +
                    "recorded, Health Connect counts those of the app first in its priority list for steps.",
                pad,
                style = small,
            )
            if (granted == false) {
                Text("Health Connect access to steps: not granted.", pad, color = MaterialTheme.colorScheme.error)
                OutlinedButton(enabled = app.health.available(), onClick = { grant.launch(app.health.permissions) }, modifier = pad) {
                    Text("Grant access")
                }
            }
            NumberField("Calories per 1000 steps", rate, { rate = it }, pad.fillMaxWidth(), clearable = true)
            NumberField("Steps a day not counted", free, { free = it }, pad.fillMaxWidth(), clearable = true)
            Text(
                "For example the steps your calorie goal already allows for. Empty calories: steps are not counted.",
                pad,
                style = small,
            )
            Button(enabled = r != null && r >= 0 && f != null && f >= 0, modifier = pad, onClick = {
                db.setSetting(STEPS_RATE, r!!.takeIf { it > 0 }?.let { fmt(it) })
                db.setSetting(STEPS_FREE, f!!.takeIf { it > 0 }?.let { fmt0(it) })
                // Entries the user has not changed follow the new rate.
                if (r > 0) {
                    for (e in db.syncedExercises().filter { it.source == STEPS_SOURCE && !it.edited && !it.deleted }) {
                        db.saveExercise(e.copy(kcal = stepsKcal(e.steps, r, f.toLong())))
                    }
                }
                app.changed()
                app.scope.launch { app.health.sync() }
                nav.pop()
            }) { Text("Save") }
            HorizontalDivider()
            SectionTitle("Work out calories per 1000 steps")
            Text(
                "From your weight and step length, at about 0.5 kcal per kg per km walked: the ACSM walking equation's " +
                    "cost above resting. Neither is kept. Step length: a walk's distance divided by its steps.",
                pad,
                style = small,
            )
            Row(pad, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Weight", weight, { weight = it }, Modifier.weight(1f))
                FilterChip(selected = !pounds, onClick = { pounds = false }, label = { Text("kg") })
                FilterChip(selected = pounds, onClick = { pounds = true }, label = { Text("lb") })
            }
            Row(pad, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Step length", step, { step = it }, Modifier.weight(1f))
                FilterChip(selected = !inches, onClick = { inches = false }, label = { Text("cm") })
                FilterChip(selected = inches, onClick = { inches = true }, label = { Text("in") })
            }
            val kg = weight.toNumber()?.let { if (pounds) it * 0.45359237 else it }
            val m = step.toNumber()?.let { if (inches) it * 0.0254 else it / 100 }
            if (kg != null && m != null && kg > 0 && m > 0) {
                val worked = fmt(stepsKcalPerThousand(kg, m))
                Row(pad, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$worked kcal per 1000 steps")
                    OutlinedButton(onClick = { rate = worked }) { Text("Use") }
                }
            }
        }
    }
}
