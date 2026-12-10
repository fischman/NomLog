package org.fischman.nomlog.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.MEALS
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.Screen
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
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
fun moreLine(n: Nutrients) = org.fischman.nomlog.Nutrient.entries.filter { it in n.more }
    .joinToString(" · ") { "${it.label} ${org.fischman.nomlog.fmtSmall(n.more.getValue(it))} ${it.unit}" }

/** Fat kinds and cholesterol. */
fun fatLine(n: Nutrients) = "Sat ${fmt(n.satFat)} g · Trans ${fmt(n.transFat)} g · Poly ${fmt(n.polyFat)} g · " +
    "Mono ${fmt(n.monoFat)} g · Chol ${fmt0(n.cholesterol)} mg"

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) =
    TopBar({ Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onBack, actions)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBar(title: @Composable () -> Unit, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = title,
        navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) } },
        actions = actions,
    )
}

/**
 * A ⋮ button and its menu. The menu opens over the button, and its items are larger than Material's default, to be
 * easier to hit.
 */
@Composable
fun DotsMenu(description: String, items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(AppIcons.MoreVert, contentDescription = description) }
        // The menu's top goes up by the button's height (48 dp), to the button's top.
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, offset = DpOffset(0.dp, (-48).dp)) {
            for ((label, action) in items) {
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.titleMedium) },
                    onClick = {
                        open = false
                        action()
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                )
            }
        }
    }
}

/** The app's menu, on the diary, week, Settings, Debug sync and About screens: those three, but not the one shown. */
@Composable
fun AppMenu(nav: Nav) {
    val screens = listOf(Screen.Settings to "Settings", Screen.DebugSync to "Debug sync", Screen.About to "About")
    DotsMenu("Menu", screens.filter { it.first != nav.current }.map { (screen, label) -> label to { nav.push(screen) } })
}

/**
 * Swiping sideways over the content: to the left for the next (day, week), to the right for the previous.
 * Vertical scrolling inside is not affected.
 */
fun Modifier.swipe(next: () -> Unit, previous: () -> Unit): Modifier = pointerInput(Unit) {
    val threshold = 56.dp.toPx()
    var dx = 0f
    detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
        if (dx <= -threshold) {
            next()
        } else if (dx >= threshold) {
            previous()
        }
    }) { _, d -> dx += d }
}

/** A box for a number; see [SelectingField]. */
@Composable
fun NumberField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    clearable: Boolean = false,
) = SelectingField(label, value, onChange, modifier, suffix, KeyboardType.Decimal, clearable)

/**
 * A one-line text box. Tapping into it selects what it holds, so typing replaces it. With [clearable], a circled ×
 * empties it while it holds text.
 */
@Composable
fun SelectingField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    clearable: Boolean = false,
) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    var focused by remember { mutableStateOf(false) }
    // The tap that gives focus also places the cursor, so select once that is done.
    LaunchedEffect(focused) {
        if (focused) {
            withFrameNanos {}
            field = field.copy(selection = TextRange(0, field.text.length))
        }
    }
    OutlinedTextField(
        value = field,
        onValueChange = {
            field = it
            if (it.text != value) onChange(it.text)
        },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        suffix = suffix?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        trailingIcon = if (clearable) ({ ClearButton(value) { onChange("") } }) else null,
    )
}

/** A calendar icon that opens the month calendar to pick a day. */
@Composable
fun CalendarButton(day: LocalDate, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) DayPickerDialog(day, { picking = false }, onPick)
    IconButton(onClick = { picking = true }) {
        Icon(
            AppIcons.DateRange,
            contentDescription = "Pick a date",
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/** For a text box's trailing icon: a circled × that empties the box, shown while there is text. */
@Composable
fun ClearButton(text: String, onClear: () -> Unit) {
    if (text.isNotEmpty()) {
        TextButton(onClick = onClear, modifier = Modifier.semantics { contentDescription = "Clear" }) {
            Text("ⓧ", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A two-line list row with a trailing value and, with [onAdd], a [QuickAddButton] at the right edge. */
@Composable
fun ListRow(
    title: String,
    subtitle: String,
    trailing: String = "",
    warning: String? = null,
    onAdd: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val clicks = if (onClick == null && onLongClick == null) {
        Modifier
    } else {
        Modifier.combinedClickable(onLongClick = onLongClick) { onClick?.invoke() }
    }
    Row(
        Modifier.fillMaxWidth().then(clicks)
            .padding(start = 16.dp, end = if (onAdd != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (warning != null) Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (trailing.isNotEmpty()) Text(trailing, Modifier.padding(start = 12.dp))
        if (onAdd != null) QuickAddButton(onAdd)
    }
}

/**
 * Shows the content for [day], sliding sideways when the day changes: a later day comes in from the right. The
 * content must take everything that depends on the day from its argument, as the old and the new day show together
 * during the slide.
 */
@Composable
fun DaySlide(day: LocalDate, modifier: Modifier = Modifier, content: @Composable (LocalDate) -> Unit) {
    AnimatedContent(day, modifier, transitionSpec = {
        val direction = if (targetState > initialState) 1 else -1
        slideInHorizontally { it * direction } togetherWith slideOutHorizontally { -it * direction }
    }, label = "day") { content(it) }
}

/** A circled +: adds the row's item as the row shows it, without asking for an amount. */
@Composable
fun QuickAddButton(onAdd: () -> Unit) {
    IconButton(onClick = onAdd) { Icon(AppIcons.AddCircle, contentDescription = "Quick add", tint = MaterialTheme.colorScheme.primary) }
}

/** Returns a function that opens the system's folder picker, at Documents, for the backup folder. */
@Composable
fun backupFolderPicker(app: org.fischman.nomlog.App): () -> Unit {
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) app.useBackupFolder(uri) }
    return {
        picker.launch(android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents"))
    }
}

/** The style of a section's title: the diary's meal titles and every list's section titles. */
val sectionTitleStyle: TextStyle @Composable get() = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(text, modifier, style = sectionTitleStyle, color = MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerDialog(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(state)
    }
}

/** Asks whether to delete [what]; [onDelete] runs if the user confirms. */
@Composable
fun ConfirmDeleteDialog(what: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete $what?") },
        confirmButton = {
            TextButton(onClick = {
                onDelete()
                onDismiss()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Picks a day (and, if [withMeal], a meal) to copy to or from. */
@Composable
fun CopyDialog(title: String, withMeal: Boolean, date: LocalDate, meal: Int, onDismiss: () -> Unit, onCopy: (LocalDate, Int) -> Unit) {
    var d by remember { mutableStateOf(date) }
    var m by remember { mutableIntStateOf(meal) }
    var picking by remember { mutableStateOf(false) }
    if (picking) DayPickerDialog(d, { picking = false }) { d = it }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(onClick = { d = d.minusDays(1) }) { Text("‹") }
                    TextButton(onClick = { picking = true }) { Text(dayLabel(d)) }
                    TextButton(onClick = { d = d.plusDays(1) }) { Text("›") }
                }
                if (withMeal) {
                    MEALS.forEachIndexed { i, name ->
                        Row(Modifier.fillMaxWidth().clickable { m = i }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = m == i, onClick = { m = i })
                            Text(name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onCopy(d, m)
                onDismiss()
            }) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Keyboard options for a name the user makes up: ask the keyboard to start each word with a capital. */
val TITLE_CASE = KeyboardOptions(capitalization = KeyboardCapitalization.Words)

@Composable
fun TextPromptDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = {
                text = it
            }, label = { Text(label) }, singleLine = true, keyboardOptions = TITLE_CASE)
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                onOk(text.trim())
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A number of steps, with the locale's thousands separators. */
fun stepsText(n: Long) = String.format(java.util.Locale.getDefault(), "%,d steps", n)
