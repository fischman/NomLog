package org.fischman.nomlog.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.Nutrient
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.fmtSmall
import kotlin.math.roundToInt

/** The parts of carbohydrate, listed before the other nutrients. */
private val CARB_PARTS = listOf(
    Nutrient.FIBER,
    Nutrient.SOLUBLE_FIBER,
    Nutrient.INSOLUBLE_FIBER,
    Nutrient.SUGARS,
    Nutrient.ADDED_SUGARS,
    Nutrient.SUGAR_ALCOHOLS,
    Nutrient.STARCH,
)

/**
 * The nutrients other than carbs, fat and protein, as (label, amount) in the order [NutrientPanel] lists them: the
 * fat kinds and cholesterol (when [fatDetail]), sodium, the parts of carbohydrate, then the rest in [Nutrient] order.
 */
fun nutrientRows(n: Nutrients, fatDetail: Boolean): List<Pair<String, String>> = buildList {
    if (fatDetail) {
        add("Saturated fat" to grams(n.satFat))
        add("Trans fat" to grams(n.transFat))
        add("Poly fat" to grams(n.polyFat))
        add("Mono fat" to grams(n.monoFat))
        add("Cholesterol" to "${fmt0(n.cholesterol)}mg")
    }
    add("Sodium" to "${fmt0(n.sodium)}mg")
    for (k in CARB_PARTS + Nutrient.entries.filter { it !in CARB_PARTS }) {
        n.more[k]?.let { add(k.label to "${fmtSmall(it)}${k.unit}") }
    }
}

fun grams(v: Double) = "${fmt(v)}g"

/**
 * A food's nutrients: carbs, fat and protein in grams with the share of their calories each gives (a bar and
 * figures), then [nutrientRows] in two columns, filled down the first column first.
 */
@Composable
fun NutrientPanel(n: Nutrients, fatDetail: Boolean) {
    val dark = isSystemInDarkTheme()
    val macros = listOf(
        Triple("Carbs", n.carb, n.carb * 4),
        Triple("Fat", n.fat, n.fat * 9),
        Triple("Protein", n.protein, n.protein * 4),
    )
    val colors = if (dark) {
        listOf(Color(0xFF8FB0FF), Color(0xFFE5B260), Color(0xFF6FD0A7))
    } else {
        listOf(Color(0xFF3A5BA9), Color(0xFFC98A1B), Color(0xFF2F8F6B))
    }
    val total = macros.sumOf { it.third }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (total > 0) {
            Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                macros.forEachIndexed { i, m ->
                    if (m.third > 0) Box(Modifier.weight(m.third.toFloat()).height(10.dp).background(colors[i]))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            macros.forEachIndexed { i, m ->
                Column(Modifier.weight(1f)) {
                    Text(grams(m.second), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(colors[i]))
                        Text(
                            m.first + if (total > 0) " ${(m.third / total * 100).roundToInt()}%" else "",
                            Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                }
            }
        }
        val rows = nutrientRows(n, fatDetail)
        val half = (rows.size + 1) / 2
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            for (col in listOf(rows.take(half), rows.drop(half))) {
                Column(Modifier.weight(1f)) {
                    for ((label, value) in col) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = muted)
                            Text(value, style = MaterialTheme.typography.bodyMedium)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
