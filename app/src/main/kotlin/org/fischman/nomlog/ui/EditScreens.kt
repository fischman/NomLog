package org.fischman.nomlog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fischman.nomlog.Activity
import org.fischman.nomlog.App
import org.fischman.nomlog.Compendium
import org.fischman.nomlog.DECLINED
import org.fischman.nomlog.Entry
import org.fischman.nomlog.Exercise
import org.fischman.nomlog.IN_SERVINGS
import org.fischman.nomlog.MEALS
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.STEPS_SOURCE
import org.fischman.nomlog.Screen
import org.fischman.nomlog.activityKcalPerMinute
import org.fischman.nomlog.barcodeText
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.fmtQty
import org.fischman.nomlog.likelyDuplicates
import org.fischman.nomlog.multiplierFor
import org.fischman.nomlog.offered
import org.fischman.nomlog.toNumber

/**
 * Asks how much of a food, in any of its [Food.measures]: servings, g/ml, or a unit its serving is described in.
 * Saving adds a diary entry and returns to the meal's search, or updates the entry being edited and returns to the
 * diary. For a recipe's ingredient, it adds the ingredient and returns to the search, or changes the ingredient
 * being edited and returns to the recipe.
 */
@Composable
fun QuantityScreen(app: App, nav: Nav, s: Screen.Quantity) {
    val food = s.food
    val measures = remember { food.measures }
    var measure by remember { mutableStateOf(food.measure(s.unit)) }
    var text by remember { mutableStateOf(fmtQty(s.servings * measure.perServing)) }
    var choosing by remember { mutableStateOf(false) }
    val typed = text.toNumber()
    val result = typed?.let { it / measure.perServing }?.takeIf { it > 0 }
    val barcodes by produceState(listOfNotNull(food.barcode)) { value = withContext(Dispatchers.IO) { app.foodDb.barcodes(food) } }

    val recipe = s.recipe
    val title = when {
        recipe != null && s.item != null -> "Edit ingredient"
        recipe != null -> "Add to ${recipe.label}"
        s.entryId == null -> "Add to ${MEALS[s.meal]}"
        else -> "Edit entry"
    }
    Scaffold(topBar = {
        TopBar(title, onBack = { nav.pop() }, actions = {
            if (recipe != null && s.item != null) {
                TextButton(onClick = {
                    recipe.items.removeAt(s.item)
                    nav.pop()
                }) { Text("Remove") }
            } else if (s.entryId != null) {
                TextButton(onClick = {
                    app.deleted(s.food.name, app.userDb.deleteEntry(s.entryId))
                    nav.home()
                }) { Text("Delete") }
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(food.name, style = MaterialTheme.typography.titleLarge)
            if (food.brand.isNotEmpty()) Text(food.brand, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(
                    if (measure.code == IN_SERVINGS) "Servings of ${food.servingLabel}" else "Amount",
                    text,
                    { text = it },
                    Modifier.weight(1f),
                    suffix = if (measures.size == 1) measure.unit else null,
                )
                // The unit; picking another restates the amount typed in it.
                if (measures.size > 1) {
                    Box {
                        OutlinedButton(onClick = { choosing = true }) {
                            Text(measure.unit)
                            Icon(AppIcons.ArrowDropDown, contentDescription = "Change unit")
                        }
                        DropdownMenu(choosing, { choosing = false }) {
                            for (m in measures) {
                                DropdownMenuItem(text = { Text(m.unit) }, onClick = {
                                    choosing = false
                                    if (typed != null) text = fmtQty(typed / measure.perServing * m.perServing)
                                    measure = m
                                })
                            }
                        }
                    }
                }
            }
            val n = food.per * (result ?: 0.0)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${fmt0(n.kcal)} kcal", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Button(enabled = result != null, onClick = {
                    if (recipe != null) {
                        val item = Entry(date = s.date, meal = s.meal, food = food, servings = result!!, unit = measure.code)
                        if (s.item != null) {
                            recipe.items[s.item] = item
                        } else {
                            recipe.items += item
                            app.logged = "Added ${food.name}"
                        }
                        nav.pop()
                    } else if (s.entryId == null) {
                        app.userDb.addEntry(s.date, s.meal, food, result!!, measure.code)
                        app.changed()
                        app.logged = "Added ${food.name}"
                        nav.pop()
                    } else {
                        app.userDb.updateEntry(s.entryId, result!!, measure.code)
                        app.changed()
                        nav.home()
                    }
                }) { Text("Save") }
            }
            NutrientPanel(n, food.per.hasFatDetail)
            if (barcodes.isNotEmpty()) {
                Text(
                    (if (barcodes.size == 1) "Barcode " else "Barcodes ") + barcodes.joinToString { barcodeText(it) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Asks how many servings of a saved meal to log (a serving is the whole meal), 1 to start, and shows its foods in the amounts that logs. Saving adds
 * them as diary entries and returns to the meal's search.
 */
@Composable
fun MealQuantityScreen(app: App, nav: Nav, s: Screen.MealQuantity) {
    val saved = s.savedMeal
    var text by remember { mutableStateOf("1") }
    val times = text.toNumber()?.takeIf { it > 0 }
    val items = saved.items.map { it.copy(servings = it.servings * (times ?: 0.0)) }
    Scaffold(topBar = { TopBar("Add to ${MEALS[s.meal]}", onBack = { nav.pop() }) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(saved.name, style = MaterialTheme.typography.titleLarge)
            NumberField("Servings", text, { text = it }, Modifier.fillMaxWidth())
            val n = items.fold(Nutrients()) { a, e -> a + e.nutrients }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${fmt0(n.kcal)} kcal", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Button(enabled = times != null, onClick = {
                    app.userDb.logSavedMeal(saved.id, s.date, s.meal, times!!)
                    app.changed()
                    app.logged = "Added ${saved.name}"
                    nav.pop()
                }) { Text("Save") }
            }
            NutrientPanel(n, n.hasFatDetail)
            for (e in items) {
                Text(
                    "${e.food.name}: ${e.quantityText}, ${fmt0(e.nutrients.kcal)} kcal",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Adds or edits an exercise, and resolves sync conflicts and likely duplicates for it.
 *
 * For an exercise entered by hand, calories follow minutes: once both are known the entry has a rate (kcal per
 * minute), editing minutes sets calories by it, and editing calories sets the rate. A new entry lists the
 * activities entered before; picking one, or typing its name, starts from its latest entry's minutes and calories,
 * and so from its rate.
 */
@Composable
fun ExerciseScreen(app: App, nav: Nav, e: Exercise) {
    val db = app.userDb
    val rules = remember { db.multipliers() }
    val dupes = remember { db.exercises(e.date).filter { likelyDuplicates(e, it) } }
    var name by remember { mutableStateOf(e.name) }
    var minutes by remember { mutableStateOf(if (e.minutes > 0) fmt(e.minutes) else "") }
    var kcal by remember { mutableStateOf(if (e.id != 0L) fmt(e.kcal) else "") }
    val manual = e.hcId == null
    var rate by remember { mutableStateOf(if (manual && e.id != 0L && e.minutes > 0) e.kcal / e.minutes else null) }
    var known by remember { mutableStateOf(if (e.id == 0L) db.recentActivities(e.category) else emptyList()) }
    // The recent activity whose removal from the list is being confirmed.
    var removing by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // The Compendium's activities (X22), for a new entry made by hand.
    val compendium = remember { if (e.id == 0L && manual) Compendium.all(context) else emptyList() }
    // The activity picked while the user is asked for their weight.
    var weighing by remember { mutableStateOf<Activity?>(null) }
    // The latest weight in Health Connect (X22), read each time the screen opens; null until read, or if there is none.
    val healthKg by produceState<Double?>(null) { if (compendium.isNotEmpty()) value = app.health.latestWeightKg() }
    val byDescription = remember(compendium) { compendium.associateBy { it.description.lowercase() } }

    /**
     * Calories per minute for an activity named as one of the Compendium's, at the weight known now: from Health
     * Connect, else as given this run of the app. So an activity entered before follows the user's weight (X22).
     */
    fun compendiumRate(activity: String): Double? {
        val a = byDescription[activity.trim().lowercase()] ?: return null
        val kg = healthKg ?: app.weightKg ?: return null
        return activityKcalPerMinute(a.met, kg)
    }

    /** [a] as a new entry would have it: a Compendium activity's calories at [compendiumRate]. */
    fun current(a: Exercise): Exercise =
        compendiumRate(a.name)?.takeIf { a.minutes > 0 }?.let { a.copy(kcal = Math.round(a.minutes * it).toDouble()) } ?: a
    fun startFrom(a: Exercise) {
        val c = current(a)
        minutes = if (c.minutes > 0) fmt(c.minutes) else ""
        kcal = fmt(c.kcal)
        rate = compendiumRate(c.name) ?: if (c.minutes > 0) c.kcal / c.minutes else null
    }

    /** Takes a Compendium activity: its description as the name, and calories per minute for a weight of [kg]. */
    fun startFrom(a: Activity, kg: Double) {
        name = a.description
        val r = activityKcalPerMinute(a.met, kg)
        rate = r
        minutes.toNumber()?.takeIf { it > 0 }?.let { kcal = fmt0(it * r) }
    }
    fun onMinutes(v: String) {
        minutes = v
        val m = v.toNumber()
        val r = rate
        if (manual && r != null && m != null && m > 0) kcal = fmt0(m * r)
    }
    fun onKcal(v: String) {
        kcal = v
        val m = minutes.toNumber()
        val c = v.toNumber()
        if (manual && m != null && m > 0 && c != null && c >= 0) rate = c / m
    }
    val pending = e.offered
    val k = kcal.toNumber()
    fun done(change: () -> Unit) {
        change()
        app.changed()
        nav.pop()
    }

    Scaffold(topBar = {
        TopBar(if (e.id == 0L) "Add exercise" else "Edit exercise", onBack = { nav.pop() }, actions = {
            if (e.id != 0L) {
                TextButton(onClick = {
                    app.deleted(e.name, db.deleteExercise(e))
                    nav.pop()
                }) { Text("Delete") }
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text("Name") },
                singleLine = true,
                keyboardOptions = TITLE_CASE,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = if (e.id == 0L) ({ ClearButton(name) { name = "" } }) else null,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Minutes", minutes, ::onMinutes, Modifier.weight(1f))
                NumberField("Calories", kcal, ::onKcal, Modifier.weight(1f))
            }
            val f = multiplierFor(e, rules)
            if (f != 1.0) Text("Counted × ${fmt(f)} (Settings → Exercise multipliers)", style = MaterialTheme.typography.bodySmall)
            if (e.source == STEPS_SOURCE) {
                Text("From Health Connect: ${stepsText(e.steps)} outside exercise sessions", style = MaterialTheme.typography.bodySmall)
            } else if (e.hcId != null) {
                Text("From Health Connect: ${e.source}, ${e.type}", style = MaterialTheme.typography.bodySmall)
            }
            if (pending != null) {
                Text(
                    "Health Connect now reports: ${pending[0]}, ${fmt0(pending[1].toDouble())} min, ${fmt0(pending[2].toDouble())} kcal",
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        done {
                            db.saveExercise(
                                e.copy(
                                    name = pending[0],
                                    minutes = pending[1].toDouble(),
                                    kcal = pending[2].toDouble(),
                                    edited = false,
                                    pending = null,
                                ),
                            )
                        }
                    }) { Text("Use synced") }
                    OutlinedButton(onClick = { done { db.saveExercise(e.copy(pending = DECLINED + e.pending)) } }) { Text("Keep mine") }
                }
            }
            if (dupes.isNotEmpty()) {
                Text(
                    "Overlaps with: " + dupes.joinToString { "${it.name} (${it.source}, ${fmt0(it.kcal)} kcal)" },
                    color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        done { (dupes + e).forEach { db.saveExercise(it.copy(dupOk = true)) } }
                    }) { Text("Keep both") }
                    OutlinedButton(onClick = {
                        val restore = dupes.map { db.deleteExercise(it) }
                        app.deleted(dupes.joinToString { it.name }) { restore.forEach { it() } }
                        nav.pop()
                    }) { Text("Keep only this") }
                }
            }
            Button(enabled = name.isNotBlank() && k != null && k >= 0, onClick = {
                val updated = e.copy(name = name.trim(), minutes = minutes.toNumber() ?: 0.0, kcal = k!!)
                done { db.saveExercise(if (e.hcId != null && updated != e) updated.copy(edited = true) else updated) }
            }) { Text("Save") }
            removing?.let { n ->
                AlertDialog(
                    onDismissRequest = { removing = null },
                    title = { Text("Remove $n from Recent?") },
                    text = { Text("The diary keeps its entries. Adding one again puts it back.") },
                    confirmButton = {
                        TextButton(onClick = {
                            db.removeRecentActivity(e.category, n)
                            app.changed()
                            known = db.recentActivities(e.category)
                            removing = null
                        }) { Text("Remove") }
                    },
                    dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
                )
            }
            weighing?.let { a ->
                WeightDialog(onDismiss = { weighing = null }) { kg ->
                    weighing = null
                    app.weightKg = kg
                    startFrom(a, kg)
                }
            }
            val matches = known.filter { it.name.contains(name.trim(), ignoreCase = true) }
            if (matches.isNotEmpty()) {
                SectionTitle("Recent", Modifier)
                for (a in matches.map { current(it) }) {
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(onLongClick = { removing = a.name }) {
                            name = a.name
                            startFrom(a)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(a.name, Modifier.weight(1f))
                        Text(
                            listOfNotNull(
                                if (a.minutes > 0) {
                                    "${fmt0(a.minutes)} min"
                                } else {
                                    null
                                },
                                "${fmt0(a.kcal)} kcal",
                            ).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // Logs the activity as its latest entry had it, for this day.
                        QuickAddButton {
                            done {
                                db.saveExercise(
                                    Exercise(date = e.date, category = e.category, name = a.name, minutes = a.minutes, kcal = a.kcal),
                                )
                            }
                        }
                    }
                }
            }
            // Activities of the Compendium matching the name, but not those among the recent ones (their rate is the
            // user's own, X18); none once the name is a Compendium activity's.
            val typedName = name.trim()
            val ofCompendium = Compendium.search(compendium, typedName).filter { a ->
                known.none { it.name.equals(a.description, ignoreCase = true) }
            }
                .takeIf { compendium.none { it.description == typedName } }
                .orEmpty()
            if (ofCompendium.isNotEmpty()) {
                SectionTitle("Compendium of Physical Activities", Modifier)
                // With the weight known, each activity's calories: for the minutes entered, else per hour; else its METs.
                val kg = healthKg ?: app.weightKg
                val mins = minutes.toNumber()?.takeIf { it > 0 }
                for (a in ofCompendium) {
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            val kg = healthKg ?: app.weightKg
                            if (kg == null) weighing = a else startFrom(a, kg)
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(a.description, Modifier.weight(1f))
                        Text(
                            when {
                                kg == null -> "${fmt(a.met)} MET"
                                mins == null -> "${fmt0(60 * activityKcalPerMinute(a.met, kg))} kcal/h"
                                else -> "${fmt0(mins * activityKcalPerMinute(a.met, kg))} kcal"
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Asks for the user's weight, in lb (first) or kg, for working out a Compendium activity's calories (X22). [onOk] gets kg.
 * Not stored: the app keeps it until it is closed (App.weightKg).
 */
@Composable
private fun WeightDialog(onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    var weight by remember { mutableStateOf("") }
    var pounds by remember { mutableStateOf(true) }
    val kg = weight.toNumber()?.takeIf { it > 0 }?.let { if (pounds) it * 0.45359237 else it }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your weight") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "The Compendium gives an activity's energy cost per kg of body weight. Your weight is used for this " +
                        "and kept until the app is closed, not stored. With access to weight in Health Connect (Settings), " +
                        "NomLog uses the latest weight there instead.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Weight", weight, { weight = it }, Modifier.weight(1f))
                    SingleChoiceSegmentedButtonRow {
                        listOf("lb" to true, "kg" to false).forEachIndexed { i, (label, lb) ->
                            SegmentedButton(
                                selected = pounds == lb,
                                onClick = { pounds = lb },
                                shape = SegmentedButtonDefaults.itemShape(i, 2),
                            ) { Text(label) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = kg != null, onClick = { onOk(kg!!) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
