package org.fischman.nomlog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.fischman.nomlog.App
import org.fischman.nomlog.CARDIO
import org.fischman.nomlog.Exercise
import org.fischman.nomlog.MEALS
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.STEPS_SOURCE
import org.fischman.nomlog.Screen
import org.fischman.nomlog.WEIGHTS
import org.fischman.nomlog.contributions
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.likelyDuplicates
import org.fischman.nomlog.multiplierFor
import org.fischman.nomlog.offered
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CATEGORY_NAMES = mapOf(CARDIO to "Cardio", WEIGHTS to "Weightlifting")

@Composable
fun DiaryScreen(app: App, nav: Nav) {
    val day = app.day
    val version = app.dataVersion.intValue
    val db = app.userDb
    var copyMeal by remember { mutableStateOf<Int?>(null) }
    var copyCategory by remember { mutableStateOf<Int?>(null) }
    var saveMeal by remember { mutableStateOf<Int?>(null) }
    var breakdown by remember { mutableStateOf<Breakdown?>(null) }

    // What a long press offered to delete: its name, and the deletion, which returns its undo.
    var deleting by remember { mutableStateOf<Pair<String, () -> () -> Unit>?>(null) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pickBackupFolder = backupFolderPicker(app)

    // A new message replaces the one showing, rather than waiting for it to time out.
    fun say(msg: String) {
        snack.currentSnackbarData?.dismiss()
        scope.launch { snack.showSnackbar(msg) }
    }

    copyMeal?.let { m ->
        CopyDialog("Copy ${MEALS[m]} to", withMeal = true, date = LocalDate.now(), meal = m, onDismiss = {
            copyMeal = null
        }) { d, toMeal ->
            val n = db.copyMeal(day, m, d, toMeal)
            app.changed()
            say("Copied $n to ${MEALS[toMeal]}, ${dayLabel(d)}")
        }
    }
    copyCategory?.let { c ->
        CopyDialog("Copy ${CATEGORY_NAMES[c]} to", withMeal = false, date = LocalDate.now(), meal = 0, onDismiss = {
            copyCategory = null
        }) { d, _ ->
            val n = db.copyExercises(day, c, d)
            app.changed()
            say("Copied $n to ${dayLabel(d)}")
        }
    }
    deleting?.let { (name, delete) ->
        ConfirmDeleteDialog(name, onDismiss = { deleting = null }) { app.deleted(name, delete()) }
    }
    breakdown?.let { BreakdownDialog(it) { breakdown = null } }
    saveMeal?.let { m ->
        TextPromptDialog("Save ${MEALS[m]} as a meal", "Meal name", "", { saveMeal = null }) { name ->
            db.saveMealAs(name, day, m)
            app.changed()
            say("Saved meal \"$name\"")
        }
    }

    Scaffold(
        topBar = {
            TopBar(dayLabel(day), actions = {
                TextButton(onClick = { app.day = day.minusDays(1) }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
                CalendarButton(day) { app.day = it }
                TextButton(onClick = { app.day = day.plusDays(1) }) { Text("›", style = MaterialTheme.typography.titleLarge) }
                AppMenu(nav)
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        // The day's content slides when the day changes; the dialogs above act on the day shown when they opened.
        DaySlide(
            app.day,
            Modifier.fillMaxSize().padding(pad).swipe(next = { app.day = app.day.plusDays(1) }, previous = {
                app.day =
                    app.day.minusDays(1)
            }),
        ) { day ->
            val entries = remember(day, version) { db.entries(day) }
            val exercises = remember(day, version) { db.exercises(day) }
            val rules = remember(version) { db.multipliers() }
            val goal = remember(day, version) { db.goalFor(day) }
            val eaten = entries.fold(Nutrients()) { a, e -> a + e.nutrients }
            val burned = exercises.sumOf { it.kcal * multiplierFor(it, rules) }
            val targets = goal.targets(burned)
            LazyColumn(Modifier.fillMaxSize()) {
                app.unexpectedBackupCall?.let { call ->
                    item {
                        Card(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        ) {
                            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                                Text(
                                    "Android backup called NomLog for a key-value backup (${call.getOrNull(1)}, " +
                                        "${call.getOrNull(0)?.toLongOrNull()?.let { whenMs(it) }}). NomLog supports only " +
                                        "full backups and passed no data to that call. ⋮ → Debug sync shows " +
                                        "what Android backup did with NomLog.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = { app.dismissUnexpectedBackupCall() }) { Text("Dismiss") }
                            }
                        }
                    }
                }
                if (app.backupFolderName == null) {
                    item {
                        Card(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                                Text(
                                    "No local copy folder. Without one, uninstalling the app can lose data. After a reinstall, " +
                                        "choose the folder used before to get the data back.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = pickBackupFolder) { Text("Choose local copy folder") }
                            }
                        }
                    }
                }
                app.backupNote?.let { note ->
                    item {
                        Text(note, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Summary(
                        goal.kcal,
                        burned,
                        eaten,
                        targets,
                        onWeek = { nav.push(Screen.Week) },
                        onBar = { label, unit, of -> breakdown = Breakdown(label, unit, contributions(entries, of)) },
                    ) { nav.push(Screen.DayNutrients) }
                }
                MEALS.forEachIndexed { m, mealName ->
                    val list = entries.filter { it.meal == m }
                    item(key = "meal$m") {
                        SectionHeader(
                            mealName,
                            fmt0(list.sumOf { it.nutrients.kcal }),
                            listOf(
                                "Copy from yesterday" to {
                                    val n = db.copyMeal(day.minusDays(1), m, day, m)
                                    app.changed()
                                    say(if (n == 0) "Nothing in yesterday's $mealName" else "Copied $n from yesterday")
                                },
                                "Copy to…" to { copyMeal = m },
                                "Save as meal…" to { if (list.isEmpty()) say("$mealName is empty") else saveMeal = m },
                            ),
                        )
                    }
                    items(list, key = { "e${it.id}" }) { e ->
                        ListRow(
                            e.food.name,
                            listOf(e.food.brand, e.quantityText).filter { it.isNotEmpty() }.joinToString(" · "),
                            fmt0(e.nutrients.kcal),
                            onLongClick = { deleting = e.food.name to { db.deleteEntry(e.id) } },
                        ) { nav.push(Screen.Quantity(e.food, e.servings, e.unit, e.id, day, m)) }
                    }
                    item(key = "add$m") {
                        TextButton(onClick = {
                            nav.push(Screen.Search(day, m))
                        }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Add food") }
                        HorizontalDivider()
                    }
                }
                for (c in listOf(CARDIO, WEIGHTS)) {
                    val list = exercises.filter { it.category == c }
                    // Weightlifting is not implemented yet; the section only shows if a sync brought some in.
                    if (c == WEIGHTS && list.isEmpty()) continue
                    item(key = "cat$c") {
                        SectionHeader(
                            CATEGORY_NAMES.getValue(c),
                            fmt0(list.sumOf { it.kcal * multiplierFor(it, rules) }),
                            listOf(
                                "Copy from yesterday" to {
                                    val n = db.copyExercises(day.minusDays(1), c, day)
                                    app.changed()
                                    say(if (n == 0) "Nothing in yesterday's ${CATEGORY_NAMES[c]}" else "Copied $n from yesterday")
                                },
                                "Copy to…" to { copyCategory = c },
                            ),
                        )
                    }
                    items(list, key = { "x${it.id}" }) { e ->
                        val f = multiplierFor(e, rules)
                        val warning = when {
                            e.offered != null -> "Health Connect has different values. Tap to choose."
                            exercises.any { likelyDuplicates(e, it) } -> "Possible duplicate. Tap to choose."
                            else -> null
                        }
                        ListRow(
                            e.name,
                            listOfNotNull(
                                if (e.minutes > 0) "${fmt0(e.minutes)} min" else null,
                                if (e.source == STEPS_SOURCE) {
                                    stepsText(e.steps)
                                } else if (e.source != "manual") {
                                    e.source
                                } else {
                                    null
                                },
                                if (f != 1.0) "${fmt0(e.kcal)} kcal × ${fmt(f)}" else null,
                            ).joinToString(" · "),
                            fmt0(e.kcal * f),
                            warning = warning,
                            onLongClick = { deleting = e.name to { db.deleteExercise(e) } },
                        ) { nav.push(Screen.ExerciseEdit(e)) }
                    }
                    if (c == CARDIO) {
                        item(key = "addx") {
                            TextButton(onClick = {
                                nav.push(Screen.ExerciseEdit(Exercise(date = day, name = "", kcal = 0.0)))
                            }, modifier = Modifier.padding(horizontal = 4.dp)) {
                                Text("Add exercise")
                            }
                            HorizontalDivider()
                        }
                    }
                }
                item {
                    Text(
                        app.syncState,
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Summary(
    goalKcal: Double,
    burned: Double,
    eaten: Nutrients,
    targets: Nutrients,
    onWeek: () -> Unit,
    onBar: (String, String, (Nutrients) -> Double) -> Unit,
    onAll: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(12.dp)) {
            // The day's calories; tapping them opens the week.
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Week", onClick = onWeek),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Stat("Goal", fmt0(goalKcal))
                Stat("Exercise", "+" + fmt0(burned))
                Stat("Food", "−" + fmt0(eaten.kcal))
                Stat("Remaining", fmt0(targets.kcal - eaten.kcal), bold = true)
            }
            // Tapping a bar lists the foods that gave its nutrient.
            val bars = listOf<Triple<String, String, (Nutrients) -> Double>>(
                Triple("Calories", "", { it.kcal }),
                Triple("Carbs", "g", { it.carb }),
                Triple("Fat", "g", { it.fat }),
                Triple("Protein", "g", { it.protein }),
                Triple("Sodium", "mg", { it.sodium }),
                Triple("Saturated fat", "g", { it.satFat }),
                Triple("Cholesterol", "mg", { it.cholesterol }),
            )
            for ((label, unit, of) in bars) {
                Bar(label, of(eaten), of(targets), unit) { onBar(label, unit.ifEmpty { "kcal" }, of) }
            }
            // Each fat kind is its own tap target.
            val kinds = listOf<Triple<String, String, (Nutrients) -> Double>>(
                Triple("Trans", "Trans fat", { it.transFat }),
                Triple("Polyunsaturated", "Polyunsaturated fat", { it.polyFat }),
                Triple("Monounsaturated", "Monounsaturated fat", { it.monoFat }),
            )
            FlowRow(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.Center) {
                kinds.forEachIndexed { i, (short, label, of) ->
                    if (i > 0) Text(" · ", Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                    Text(
                        "$short ${fmt(of(eaten))}g",
                        Modifier.clickable(onClickLabel = "$label by food") { onBar(label, "g", of) }.padding(vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            TextButton(onClick = onAll, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("All nutrients") }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, bold: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = if (bold) FontWeight.Bold else null)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Bar(label: String, value: Double, target: Double, unit: String, onClick: () -> Unit) {
    val over = value > target
    Column(Modifier.clickable(onClickLabel = "$label by food", onClick = onClick).padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                "${fmt0(value)} / ${fmt0(target)}$unit",
                style = MaterialTheme.typography.bodySmall,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        LinearProgressIndicator(
            progress = { if (target > 0) (value / target).coerceIn(0.0, 1.0).toFloat() else 0f },
            modifier = Modifier.fillMaxWidth(),
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            drawStopIndicator = {},
        ) // without Material's dot at the end of the track
    }
}

@Composable
private fun SectionHeader(title: String, kcal: String, menu: List<Pair<String, () -> Unit>>) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        Text(kcal, style = sectionTitleStyle)
        DotsMenu("$title menu", menu)
    }
}

private fun whenMs(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
