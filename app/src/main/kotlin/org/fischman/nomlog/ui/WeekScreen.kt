package org.fischman.nomlog.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.App
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.multiplierFor
import org.fischman.nomlog.weekOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private val DOW: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d")

/**
 * The week containing the diary's day; weeks end on the day set in Settings, or on the weekday of a day picked in
 * the calendar here. Per day: net calories (food minus exercise) against the calorie goal, and
 * macros against that day's targets. Days in the future and days without food logged are grey and left out of the
 * totals.
 */
@Composable
fun WeekScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val db = app.userDb
    val weekEnd = app.pickedWeekEnd ?: app.weekEndDay
    val days = remember(app.day, weekEnd, version) { weekOf(app.day, weekEnd) }
    val today = LocalDate.now()

    Scaffold(
        topBar = {
            TopBar("${days.first().format(SHORT)} – ${days.last().format(SHORT)}", onBack = { nav.pop() }, actions = {
                TextButton(onClick = { app.day = app.day.minusDays(7) }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
                // The week shown becomes the seven days ending on the picked day, and stays aligned so.
                CalendarButton(days.last()) {
                    app.pickedWeekEnd = it.dayOfWeek
                    app.day = it
                }
                TextButton(onClick = { app.day = app.day.plusDays(7) }) { Text("›", style = MaterialTheme.typography.titleLarge) }
                AppMenu(nav)
            })
        },
    ) { pad ->
        // The week's content slides when the week changes; a week is told by its last day.
        DaySlide(
            days.last(),
            Modifier.fillMaxSize().padding(pad)
                .swipe(next = { app.day = app.day.plusDays(7) }, previous = { app.day = app.day.minusDays(7) }),
        ) { end ->
            val days = (6L downTo 0L).map { end.minusDays(it) }
            val food = remember(days, version) { db.foodTotals(days.first(), days.last()) }
            val rules = remember(version) { db.multipliers() }
            val burned = remember(days, version) {
                db.exercises(days.first(), days.last()).groupBy { it.date }.mapValues { (_, l) ->
                    l.sumOf {
                        it.kcal *
                            multiplierFor(it, rules)
                    }
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // Per day: actual and target. Net calories compare with the plain goal; the other targets follow the
                // day's exercise-extended budget.
                val rows = days.map { d ->
                    val goal = db.goalFor(d)
                    val ex = burned[d] ?: 0.0
                    val eaten = food[d] ?: Nutrients()
                    Triple(d, eaten.copy(kcal = eaten.kcal - ex), goal.targets(ex).copy(kcal = goal.kcal))
                }

                // A day without food logged is taken as not tracked, whatever exercise it has.
                fun counts(d: LocalDate) = d <= today && d in food
                val counted = rows.filter { counts(it.first) }
                val actual = counted.fold(Nutrients()) { a, r -> a + r.second }
                val target = counted.fold(Nutrients()) { a, r -> a + r.third }
                for (columns in listOf(MACROS, FATS)) {
                    Line(listOf("") + columns.map { it.label }, bold = true)
                    HorizontalDivider()
                    for ((d, net, t) in rows) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                app.day = d
                                nav.home()
                            },
                        ) {
                            Cells(columns, d.format(DOW), net, t, dim = !counts(d), bold = d == app.day)
                        }
                        HorizontalDivider()
                    }
                    Row(Modifier.fillMaxWidth()) { Cells(columns, "Total", actual, target, bold = true) }
                    if (counted.isNotEmpty()) {
                        val f = 1.0 / counted.size
                        Row(Modifier.fillMaxWidth()) { Cells(columns, "Average", actual * f, target * f) }
                    }
                    Text(
                        if (columns === MACROS) {
                            "Each cell is actual over target. Net kcal is food minus exercise. Carbs, fat and protein in g; " +
                                "sodium in mg. Days without food logged are grey and are left out of the total and the average."
                        } else {
                            "Kinds of fat in g; cholesterol in mg. Trans, polyunsaturated and monounsaturated fat have no target. " +
                                "Foods that do not list a value count as 0."
                        },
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
private fun Line(cells: List<String>, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        cells.forEachIndexed { i, c -> Cell(c, null, if (i == 0) 1.3f else 1f, bold = bold) }
    }
}

/** A column of the week tables. Without [hasTarget] only the actual value is shown. */
private class Col(val label: String, val hasTarget: Boolean = true, val value: (Nutrients) -> Double)

private val MACROS = listOf(
    Col("Net kcal") { it.kcal },
    Col("Carbs") { it.carb },
    Col("Fat") { it.fat },
    Col("Protein") { it.protein },
    Col("Sodium") { it.sodium },
)
private val FATS = listOf(
    Col("Sat fat") { it.satFat },
    Col("Trans", false) { it.transFat },
    Col("Poly", false) { it.polyFat },
    Col("Mono", false) { it.monoFat },
    Col("Chol") { it.cholesterol },
)

@Composable
private fun RowScope.Cells(columns: List<Col>, label: String, a: Nutrients, t: Nutrients, dim: Boolean = false, bold: Boolean = false) {
    Cell(label, null, 1.3f, dim, bold)
    for (c in columns) {
        val v = c.value(a)
        if (c.hasTarget) {
            Cell(fmt0(v), fmt0(c.value(t)), 1f, dim, bold, over = v > c.value(t))
        } else {
            Cell(fmt(v), "", 1f, dim, bold)
        }
    }
}

@Composable
private fun RowScope.Cell(top: String, bottom: String?, weight: Float, dim: Boolean = false, bold: Boolean = false, over: Boolean = false) {
    // A dimmed row (a day that does not count) is grey throughout, at the strength of disabled text.
    val grey = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val color = when {
        dim -> grey
        over -> MaterialTheme.colorScheme.error
        else -> Color.Unspecified
    }
    Column(Modifier.weight(weight).padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(
            top,
            Modifier.fillMaxWidth(),
            textAlign = if (bottom == null && weight > 1f) TextAlign.Start else TextAlign.End,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else null,
            color = color,
            maxLines = 1,
        )
        if (bottom != null) {
            Text(
                bottom,
                Modifier.fillMaxWidth(),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.labelSmall,
                color = if (dim) grey else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
