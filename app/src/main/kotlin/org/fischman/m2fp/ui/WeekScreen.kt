package org.fischman.m2fp.ui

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
import org.fischman.m2fp.App
import org.fischman.m2fp.Nav
import org.fischman.m2fp.Nutrients
import org.fischman.m2fp.Screen
import org.fischman.m2fp.fmt0
import org.fischman.m2fp.multiplierFor
import org.fischman.m2fp.weekOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private val DOW: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d")

/**
 * The week containing the diary's day. Per day: net calories (food minus exercise) against the calorie goal, and
 * macros against that day's targets. Days in the future are left out of the totals.
 */
@Composable
fun WeekScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val db = app.userDb
    val days = remember(app.day, version) { weekOf(app.day, app.weekEndDay) }
    val food = remember(days, version) { db.foodTotals(days.first(), days.last()) }
    val rules = remember(version) { db.multipliers() }
    val burned = remember(days, version) {
        db.exercises(days.first(), days.last()).groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.kcal * multiplierFor(it, rules) } }
    }
    val today = LocalDate.now()

    Scaffold(
        topBar = {
            TopBar("${days.first().format(SHORT)} – ${days.last().format(SHORT)}", actions = {
                TextButton(onClick = { app.day = app.day.minusDays(7) }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
                TextButton(onClick = { app.day = today }) { Text("This week") }
                TextButton(onClick = { app.day = app.day.plusDays(7) }) { Text("›", style = MaterialTheme.typography.titleLarge) }
            })
        },
        bottomBar = { TabBar(nav) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Line(listOf("", "Net kcal", "Carbs", "Fat", "Protein", "Sodium"), bold = true)
            HorizontalDivider()
            var actual = Nutrients()
            var target = Nutrients()
            var counted = 0
            for (d in days) {
                val goal = db.goalFor(d)
                val ex = burned[d] ?: 0.0
                val eaten = food[d] ?: Nutrients()
                // Net calories compare with the plain goal; macro targets follow the day's exercise-extended budget.
                val t = goal.targets(ex).copy(kcal = goal.kcal)
                val net = eaten.copy(kcal = eaten.kcal - ex)
                if (d <= today) { actual += net; target += t; counted++ }
                Row(Modifier.fillMaxWidth().clickable { app.day = d; nav.tab(Screen.Diary) }) {
                    Cells(d.format(DOW), net, t, dim = d > today, bold = d == app.day)
                }
                HorizontalDivider()
            }
            Row(Modifier.fillMaxWidth()) { Cells("Total", actual, target, bold = true) }
            if (counted > 0) {
                val f = 1.0 / counted
                Row(Modifier.fillMaxWidth()) { Cells("Average", actual * f, target * f) }
            }
            Text("Each cell is actual over target. Net kcal is food minus exercise. Carbs, fat and protein in g; sodium in mg.", Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Line(cells: List<String>, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        cells.forEachIndexed { i, c -> Cell(c, null, if (i == 0) 1.3f else 1f, bold = bold) }
    }
}

@Composable
private fun RowScope.Cells(label: String, a: Nutrients, t: Nutrients, dim: Boolean = false, bold: Boolean = false) {
    Cell(label, null, 1.3f, dim, bold)
    for ((v, g) in listOf(a.kcal to t.kcal, a.carb to t.carb, a.fat to t.fat, a.protein to t.protein, a.sodium to t.sodium)) {
        Cell(fmt0(v), fmt0(g), 1f, dim, bold, over = v > g)
    }
}

@Composable
private fun RowScope.Cell(top: String, bottom: String?, weight: Float, dim: Boolean = false, bold: Boolean = false, over: Boolean = false) {
    val color = when {
        over -> MaterialTheme.colorScheme.error
        dim -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> Color.Unspecified
    }
    Column(Modifier.weight(weight).padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(top, Modifier.fillMaxWidth(), textAlign = if (bottom == null && weight > 1f) TextAlign.Start else TextAlign.End,
            style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else null, color = color, maxLines = 1)
        if (bottom != null) Text(bottom, Modifier.fillMaxWidth(), textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
