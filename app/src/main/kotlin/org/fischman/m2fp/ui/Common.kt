package org.fischman.m2fp.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.fischman.m2fp.MEALS
import org.fischman.m2fp.Nav
import org.fischman.m2fp.Nutrients
import org.fischman.m2fp.Screen
import org.fischman.m2fp.fmt
import org.fischman.m2fp.fmt0
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d")

fun dayLabel(d: LocalDate): String = when (d) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    LocalDate.now().plusDays(1) -> "Tomorrow"
    else -> d.format(DAY_FORMAT)
}

fun macroLine(n: Nutrients) = "C ${fmt(n.carb)} g · F ${fmt(n.fat)} g · P ${fmt(n.protein)} g · Na ${fmt0(n.sodium)} mg"

/** The other nutrients a food lists, e.g. "Sugars 12 g · Fiber 3 g". */
fun moreLine(n: Nutrients) = org.fischman.m2fp.Nutrient.entries.filter { it in n.more }
    .joinToString(" · ") { "${it.label} ${org.fischman.m2fp.fmtSmall(n.more.getValue(it))} ${it.unit}" }

/** Fat kinds and cholesterol. */
fun fatLine(n: Nutrients) = "Sat ${fmt(n.satFat)} g · Trans ${fmt(n.transFat)} g · Poly ${fmt(n.polyFat)} g · " +
    "Mono ${fmt(n.monoFat)} g · Chol ${fmt0(n.cholesterol)} mg"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) } },
        actions = actions,
    )
}

/**
 * Swiping sideways over the content: to the left for the next (day, week), to the right for the previous.
 * Vertical scrolling inside is not affected.
 */
fun Modifier.swipe(next: () -> Unit, previous: () -> Unit): Modifier = pointerInput(Unit) {
    val threshold = 56.dp.toPx()
    var dx = 0f
    detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (dx <= -threshold) next() else if (dx >= threshold) previous() }) { _, d -> dx += d }
}

@Composable
fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, suffix: String? = null) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        suffix = suffix?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

/** A calendar icon that opens the month calendar to pick a day. */
@Composable
fun CalendarButton(day: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) DayPickerDialog(day, { picking = false }, onPick)
    IconButton(onClick = { picking = true }) {
        Icon(Icons.Filled.DateRange, contentDescription = "Pick a date",
            tint = MaterialTheme.colorScheme.primary)
    }
}

/** For a text box's trailing icon: a circled × that empties the box, shown while there is text. */
@Composable
fun ClearButton(text: String, onClear: () -> Unit) {
    if (text.isNotEmpty()) TextButton(onClick = onClear, modifier = Modifier.semantics { contentDescription = "Clear" }) {
        Text("ⓧ", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A two-line list row with a trailing value. */
@Composable
fun ListRow(title: String, subtitle: String, trailing: String = "", warning: String? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (warning != null) Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (trailing.isNotEmpty()) Text(trailing, Modifier.padding(start = 12.dp))
    }
}

/** Returns a function that opens the system's folder picker, at Documents, for the backup folder. */
@Composable
fun backupFolderPicker(app: org.fischman.m2fp.App): () -> Unit {
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) app.useBackupFolder(uri) }
    return { picker.launch(android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerDialog(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }) {
        DatePicker(state)
    }
}

/** Picks a target day (and, if [withMeal], a meal) for "copy to". */
@Composable
fun CopyToDialog(title: String, withMeal: Boolean, date: LocalDate, meal: Int, onDismiss: () -> Unit, onCopy: (LocalDate, Int) -> Unit) {
    var d by remember { mutableStateOf(date) }
    var m by remember { mutableIntStateOf(meal) }
    var picking by remember { mutableStateOf(false) }
    if (picking) DayPickerDialog(d, { picking = false }) { d = it }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { d = d.minusDays(1) }) { Text("‹") }
                    TextButton(onClick = { picking = true }) { Text(dayLabel(d)) }
                    TextButton(onClick = { d = d.plusDays(1) }) { Text("›") }
                }
                if (withMeal) MEALS.forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().clickable { m = i }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = m == i, onClick = { m = i })
                        Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCopy(d, m); onDismiss() }) { Text("Copy") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun TextPromptDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text.trim()); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
