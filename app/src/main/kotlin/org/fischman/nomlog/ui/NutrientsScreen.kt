package org.fischman.nomlog.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.App
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrient
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.contributions
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.fmtSmall

/**
 * The diary day's total of every nutrient. The ones beyond the diary summary's are listed only by some foods, so
 * each says how many of the day's entries count towards it.
 */
@Composable
fun DayNutrientsScreen(app: App, nav: Nav) {
    val version = app.dataVersion.intValue
    val entries = remember(app.day, version) { app.userDb.entries(app.day) }
    val total = entries.fold(Nutrients()) { a, e -> a + e.nutrients }
    var breakdown by remember { mutableStateOf<Breakdown?>(null) }
    breakdown?.let { BreakdownDialog(it) { breakdown = null } }
    Scaffold(topBar = { TopBar("Nutrients, ${dayLabel(app.day)}", onBack = { nav.pop() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            // Tapping a row lists the foods that gave its nutrient.
            fun show(label: String, unit: String, of: (Nutrients) -> Double) {
                breakdown = Breakdown(label, unit, contributions(entries, of))
            }
            ListRow("Calories", "", "${fmt0(total.kcal)} kcal") { show("Calories", "kcal") { it.kcal } }
            ListRow("Carbohydrate", "", "${fmt(total.carb)}g") { show("Carbohydrate", "g") { it.carb } }
            ListRow("Fat", "", "${fmt(total.fat)}g") { show("Fat", "g") { it.fat } }
            ListRow("Saturated fat", "", "${fmt(total.satFat)}g") { show("Saturated fat", "g") { it.satFat } }
            ListRow("Trans fat", "", "${fmt(total.transFat)}g") { show("Trans fat", "g") { it.transFat } }
            ListRow("Polyunsaturated fat", "", "${fmt(total.polyFat)}g") { show("Polyunsaturated fat", "g") { it.polyFat } }
            ListRow("Monounsaturated fat", "", "${fmt(total.monoFat)}g") { show("Monounsaturated fat", "g") { it.monoFat } }
            ListRow("Cholesterol", "", "${fmt0(total.cholesterol)}mg") { show("Cholesterol", "mg") { it.cholesterol } }
            ListRow("Protein", "", "${fmt(total.protein)}g") { show("Protein", "g") { it.protein } }
            ListRow("Sodium", "", "${fmt0(total.sodium)}mg") { show("Sodium", "mg") { it.sodium } }
            for (n in Nutrient.entries) {
                val listing = entries.count { n in it.food.per.more }
                if (listing > 0) {
                    ListRow(n.label, "from $listing of ${entries.size} entries", "${fmtSmall(total.more.getValue(n))}${n.unit}") {
                        show(n.label, n.unit) { it.more[n] ?: 0.0 }
                    }
                }
            }
            Text(
                "A food that does not list a nutrient adds nothing to its total, so totals can be undercounts. Nutrients " +
                    "no entry lists are left out.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
