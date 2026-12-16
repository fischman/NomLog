package org.fischman.nomlog.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NonInteractiveScrollbarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.Entry
import org.fischman.nomlog.MEALS
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.fmtSmall
import kotlin.math.roundToInt

/** A nutrient's [label] and [unit], and the day's entries that gave some of it, with how much each gave. */
data class Breakdown(val label: String, val unit: String, val rows: List<Pair<Entry, Double>>)

/** The dialog's side margins: 3/4 of [AlertDialog]'s 24 dp. The scrollbar sits centred in the right one. */
private val Side = 18.dp

/**
 * The foods that gave a nutrient, most first, each with its amount and share of the total. Laid out by hand rather
 * than with [AlertDialog], whose fixed 24 dp padding leaves the sides and the space around Close wider than needed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakdownDialog(b: Breakdown, onDismiss: () -> Unit) {
    val total = b.rows.sumOf { it.second }
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                Column(Modifier.padding(top = 24.dp)) {
                    Text(
                        "${b.label}: ${amount(total)} ${b.unit}",
                        Modifier.padding(start = Side, end = Side, bottom = 16.dp),
                        style = MaterialTheme.typography.headlineSmall,
                        color = AlertDialogDefaults.titleContentColor,
                    )
                    if (b.rows.isEmpty()) {
                        Text(
                            "No food logged today has any.",
                            Modifier.padding(horizontal = Side),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Rows(b, total)
                    }
                    // TextButton pads its label by 12 dp, so this lines the label up with the rows' right edge.
                    TextButton(onClick = onDismiss, Modifier.align(Alignment.End).padding(end = Side - 12.dp, top = 4.dp, bottom = 8.dp)) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

@Composable
private fun Rows(b: Breakdown, total: Double) {
    val state = rememberLazyListState()
    LazyColumn(
        Modifier
            .heightIn(max = 480.dp)
            .nonInteractiveScrollbar(
                state.scrollIndicatorState!!,
                Orientation.Vertical,
                isFadeEnabled = false,
                crossAxisTrackInset = (Side - NonInteractiveScrollbarDefaults.Thickness) / 2,
            ),
        state = state,
        contentPadding = PaddingValues(horizontal = Side),
    ) {
        items(b.rows, key = { it.first.id }) { (e, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.food.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${MEALS[e.meal]} · ${e.quantityText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
                    Text("${amount(v)} ${b.unit}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${(v / total * 100).roundToInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** An amount for [BreakdownDialog]: whole numbers from 10 up, small ones (0.4 g, 5.25 µg) kept readable. */
private fun amount(v: Double) = if (v >= 10) fmt0(v) else fmtSmall(v)
