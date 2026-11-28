package org.fischman.m2fp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fischman.m2fp.App
import org.fischman.m2fp.DECLINED
import org.fischman.m2fp.Exercise
import org.fischman.m2fp.MEALS
import org.fischman.m2fp.Nav
import org.fischman.m2fp.Screen
import org.fischman.m2fp.fmt
import org.fischman.m2fp.fmt0
import org.fischman.m2fp.likelyDuplicates
import org.fischman.m2fp.multiplierFor
import org.fischman.m2fp.offered
import org.fischman.m2fp.toNumber

/**
 * Asks how much of a food: a number of servings, or (when the serving's size is known) an amount in g/ml.
 * Saving adds a diary entry, or updates the one being edited, and returns to the diary.
 */
@Composable
fun QuantityScreen(app: App, nav: Nav, s: Screen.Quantity) {
    val food = s.food
    val amount = food.servingAmount
    var units by remember { mutableStateOf(amount != null && (s.inUnits || food.per100)) }
    var text by remember { mutableStateOf(fmt(if (units && amount != null) s.servings * amount else s.servings)) }
    val typed = text.toNumber()
    val result = typed?.let { if (units && amount != null) it / amount else it }?.takeIf { it > 0 }

    Scaffold(topBar = {
        TopBar(if (s.entryId == null) "Add to ${MEALS[s.meal]}" else "Edit entry", onBack = { nav.pop() }, actions = {
            if (s.entryId != null) TextButton(onClick = { app.deleted(s.food.name, app.userDb.deleteEntry(s.entryId)); nav.home() }) { Text("Delete") }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(food.name, style = MaterialTheme.typography.titleLarge)
            if (food.brand.isNotEmpty()) Text(food.brand, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (amount != null && !food.per100) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !units, onClick = { if (units) { units = false; text = fmt((typed ?: 0.0) / amount) } },
                    label = { Text("Servings") })
                FilterChip(selected = units, onClick = { if (!units) { units = true; text = fmt((typed ?: 0.0) * amount) } },
                    label = { Text(food.servingUnit) })
            }
            NumberField(if (units) "Amount" else "Servings of ${food.servingDesc}", text, { text = it }, Modifier.fillMaxWidth(),
                suffix = if (units) (if (food.per100) "g/ml" else food.servingUnit) else null)
            val n = food.per * (result ?: 0.0)
            Text("${fmt0(n.kcal)} kcal", style = MaterialTheme.typography.headlineSmall)
            Text(macroLine(n))
            if (food.per.hasFatDetail) Text(fatLine(n))
            if (n.more.isNotEmpty()) Text(moreLine(n), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = result != null, onClick = {
                if (s.entryId == null) app.userDb.addEntry(s.date, s.meal, food, result!!, units)
                else app.userDb.updateEntry(s.entryId, result!!, units)
                app.changed()
                nav.home()
            }) { Text("Save") }
        }
    }
}

/** Adds or edits an exercise, and resolves sync conflicts and likely duplicates for it. */
@Composable
fun ExerciseScreen(app: App, nav: Nav, e: Exercise) {
    val db = app.userDb
    val rules = remember { db.multipliers() }
    val dupes = remember { db.exercises(e.date).filter { likelyDuplicates(e, it) } }
    var name by remember { mutableStateOf(e.name) }
    var minutes by remember { mutableStateOf(if (e.minutes > 0) fmt(e.minutes) else "") }
    var kcal by remember { mutableStateOf(if (e.id != 0L) fmt(e.kcal) else "") }
    val pending = e.offered
    val k = kcal.toNumber()
    fun done(change: () -> Unit) { change(); app.changed(); nav.pop() }

    Scaffold(topBar = {
        TopBar(if (e.id == 0L) "Add exercise" else "Edit exercise", onBack = { nav.pop() }, actions = {
            if (e.id != 0L) TextButton(onClick = { app.deleted(e.name, db.deleteExercise(e)); nav.pop() }) { Text("Delete") }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Minutes", minutes, { minutes = it }, Modifier.weight(1f))
                NumberField("Calories", kcal, { kcal = it }, Modifier.weight(1f))
            }
            val f = multiplierFor(e, rules)
            if (f != 1.0) Text("Counted × ${fmt(f)} (Settings → Exercise multipliers)", style = MaterialTheme.typography.bodySmall)
            if (e.hcId != null) Text("From Health Connect: ${e.source}, ${e.type}", style = MaterialTheme.typography.bodySmall)
            if (pending != null) {
                Text("Health Connect now reports: ${pending[0]}, ${fmt0(pending[1].toDouble())} min, ${fmt0(pending[2].toDouble())} kcal",
                    color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        done { db.saveExercise(e.copy(name = pending[0], minutes = pending[1].toDouble(), kcal = pending[2].toDouble(), edited = false, pending = null)) }
                    }) { Text("Use synced") }
                    OutlinedButton(onClick = { done { db.saveExercise(e.copy(pending = DECLINED + e.pending)) } }) { Text("Keep mine") }
                }
            }
            if (dupes.isNotEmpty()) {
                Text("Overlaps with: " + dupes.joinToString { "${it.name} (${it.source}, ${fmt0(it.kcal)} kcal)" },
                    color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { done { (dupes + e).forEach { db.saveExercise(it.copy(dupOk = true)) } } }) { Text("Keep both") }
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
        }
    }
}
