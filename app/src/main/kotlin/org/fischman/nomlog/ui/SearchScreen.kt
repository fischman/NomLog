package org.fischman.nomlog.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fischman.nomlog.App
import org.fischman.nomlog.Entry
import org.fischman.nomlog.Food
import org.fischman.nomlog.FoodJson
import org.fischman.nomlog.GENERIC
import org.fischman.nomlog.IN_SERVINGS
import org.fischman.nomlog.MEALS
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Screen
import org.fischman.nomlog.SearchItem
import org.fischman.nomlog.UserDb
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.rankedPer100
import org.fischman.nomlog.scanLookup
import org.fischman.nomlog.searchOrder
import org.fischman.nomlog.searchWords
import org.fischman.nomlog.storeItemBarcodes
import org.fischman.nomlog.toNumber
import org.fischman.nomlog.typedBarcode
import java.time.LocalDate

/** Chrome, which gets the web search's query as shared text (see searchWeb). */
private const val CHROME = "com.android.chrome"

/** How many recently used foods the list shows (more if foods are first used while it is open). */
private const val RECENT = 30

/** The scanner's 2D formats; the rest are linear (scanLookup). */
private val TWO_D_FORMATS = setOf(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_PDF417, Barcode.FORMAT_AZTEC)

/** A row of the food search: a saved meal, one of the user's foods, or a food-database match. */
private sealed interface Pick {
    data class Meal(val meal: UserDb.SavedMeal) : Pick
    data class Mine(val food: Food) : Pick
    data class Db(val food: Food) : Pick
}

/**
 * Picks a food for a meal. Before anything is typed the list shows the saved meals and foods logged before, most
 * recently logged first ([searchOrder]), each food with the amount of its latest diary entry, which is also what
 * picking it starts from. Typing searches saved meals, the user's foods and the food database, and ranks them all
 * alike. A search of only digits, 8 to 14 of them, is a barcode: the food it belongs to takes the place of the
 * database matches.
 *
 * With [recipe], it picks an ingredient for that recipe instead: no saved meals, and not the recipe itself or a
 * recipe that contains it.
 *
 * Before anything is typed, the rows keep the order they first showed in while the screen is open
 * ([Screen.Search.recentOrder]): logging one does not move it to the top. What is first logged meanwhile goes at the end.
 */
@Composable
fun SearchScreen(app: App, nav: Nav, s: Screen.Search) {
    val date = s.date
    val meal = s.meal
    val recipe = s.recipe
    val db = app.userDb
    val version = app.dataVersion.intValue
    // The search box's text, and the search the list shows: a row's + empties the box but keeps the list.
    var box by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var dbFoods by remember { mutableStateOf<List<Food>>(emptyList()) }
    val excluded = remember(version) { recipe?.recipe?.food?.id?.let { db.recipesContaining(it) + it } ?: emptySet() }
    val typedText = searchWords(query).isNotEmpty()
    // Saved meals and the user's foods: before anything is typed, only those logged before.
    val mine = remember(query, version) {
        val meals = if (recipe != null) emptyList() else db.savedMeals(query).filter { typedText || it.lastUsed > 0 }
        val foods = db.searchFoods(query, app.foodDb.serving, RECENT + s.recentOrder.size + meals.size, usedOnly = !typedText).filter {
            it.first.id !in excluded
        }
        meals.map { SearchItem<Pick>(Pick.Meal(it), "m${it.id}", it.name, lastUsed = it.lastUsed) } +
            foods.map { (f, used) -> SearchItem<Pick>(Pick.Mine(f), "f${f.id}", f.name, f.brand, rankedPer100(f), used) }
    }
    // When each row was last logged as of this search, so that logging one (a row's +) does not move it (F17).
    val usedAtQuery = remember(query) { mine.associate { it.id to it.lastUsed } }
    val focus = remember { FocusRequester() }
    // A food logged before starts from the amount, and the unit, of its latest entry; any other from one serving.
    val last = remember(version) { db.lastAmounts() }
    fun amount(f: Food) = last[f.id] ?: (1.0 to IN_SERVINGS)

    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Says what was logged. A new message replaces the one showing, rather than waiting for it to time out.
    fun say(msg: String) {
        snack.currentSnackbarData?.dismiss()
        scope.launch { snack.showSnackbar(msg) }
    }

    // What a screen this one opened logged before it came back here.
    LaunchedEffect(Unit) {
        app.logged?.let {
            app.logged = null
            say(it)
        }
    }

    /** Logs the food in the amount its row shows, and empties the search box for the next food. */
    fun quickAdd(f: Food) = amount(f).let { (servings, unit) ->
        box = ""
        if (recipe != null) {
            recipe.items += Entry(date = date, meal = meal, food = f, servings = servings, unit = unit)
        } else {
            db.addEntry(date, meal, f, servings, unit)
            app.changed()
        }
        say("Added ${f.name}")
    }

    /** Logs a number of calories as [GENERIC], in kcal. */
    fun quickCal(kcal: Double) {
        val inKcal = GENERIC.measures.first { it.unit == "kcal" }
        db.addEntry(date, meal, GENERIC, kcal / inKcal.perServing, inKcal.code)
        app.changed()
        say("Added ${GENERIC.name}, ${fmt0(kcal)} kcal")
    }
    fun choose(f: Food) = amount(f).let { (servings, unit) -> nav.push(Screen.Quantity(f, servings, unit, null, date, meal, recipe)) }

    // A food created from here is logged to the meal, but not added to a recipe: it is then in the list to pick.
    fun createFood(barcode: Long?, photograph: Boolean = false) = nav.push(
        if (recipe != null) {
            Screen.FoodEdit(null, barcode, photograph = photograph)
        } else {
            Screen.FoodEdit(null, barcode, date, meal, photograph)
        },
    )
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var webHelp by remember { mutableStateOf(false) }

    /**
     * Asks Google for the food's nutrition as JSON (FoodJson.webSearchQuery), in the browser: the app has no internet
     * permission. "New food" opens behind it, so that coming back is where its answer is pasted. The query is shared
     * to Chrome as text, which Chrome searches as if typed: a signed-in Chrome opening a Google AI Mode URL from
     * another app waits about 5 s and then asks to confirm the query (user, 2026-12-11). Without Chrome, the default
     * browser opens the AI Mode URL.
     */
    fun searchWeb() {
        createFood(null)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, FoodJson.webSearchQuery(query))
        try {
            context.startActivity(share.setPackage(CHROME))
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FoodJson.webSearchUrl(query))))
            } catch (e: ActivityNotFoundException) {
                message = "No browser to search the web with"
            }
        }
    }
    var missingBarcode by remember { mutableStateOf<Long?>(null) }

    /** The food a barcode belongs to: the user's foods first, then the food database. */
    // A food for a store's label for a weighed item is found by any package of that item: a custom food first.
    fun byBarcode(numbers: List<Long>): Food? = numbers.firstNotNullOfOrNull { n ->
        val item = storeItemBarcodes(n)
        db.foodByBarcode(n) ?: item?.let { db.foodByBarcodes(it) } ?: app.foodDb.byBarcode(n) ?: item?.let { app.foodDb.byBarcodes(it, n) }
    }
    val typed = remember(query) { typedBarcode(query) }
    val typedFood = remember(typed, version) { byBarcode(typed) }

    /** Opens Google Play services' scan screen and goes on with the food the barcode belongs to. */
    fun scan() {
        // All formats: stores' markdown stickers use Code 128 (embeddedBarcodes), and GS1 Digital Link QR codes carry a GTIN.
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { b ->
                val raw = b.rawValue ?: ""
                val lookup = scanLookup(raw, linear = b.format !in TWO_D_FORMATS, upcE = b.format == Barcode.FORMAT_UPC_E)
                val n = lookup.exact.firstOrNull()
                val food = byBarcode(lookup.exact) ?: byBarcode(lookup.embedded)
                when {
                    food == null && n == null -> message = "No food found for code $raw"
                    food != null -> choose(food)
                    else -> missingBarcode = n
                }
            }
            // Play services fetches its scanner module on first use if it is not there yet, and says so here.
            .addOnFailureListener { message = "Scan failed: ${it.message}" }
    }

    if (webHelp) {
        WebSearchHelp(onDismiss = { webHelp = false }) { hide ->
            webHelp = false
            if (hide) db.setSetting(WEB_SEARCH_HELP_HIDDEN, "1")
            searchWeb()
        }
    }
    message?.let { m ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(m) },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }
    missingBarcode?.let { b ->
        AlertDialog(
            onDismissRequest = { missingBarcode = null },
            text = { Text("No food with barcode $b." + if (app.foodDb.available) "" else "\n\n${app.foodDb.error}") },
            confirmButton = {
                TextButton(onClick = {
                    missingBarcode = null
                    createFood(b)
                }) { Text("Create food") }
            },
            dismissButton = {
                TextButton(onClick = {
                    missingBarcode = null
                    scan()
                }) { Text("Scan again") }
            },
        )
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        if (searchWords(query).isEmpty() || typed.isNotEmpty()) {
            dbFoods = emptyList()
        } else {
            delay(100) // let fast typing settle
            dbFoods = withContext(Dispatchers.IO) { app.foodDb.search(query) }
        }
    }

    // Appends another day's meal to this one.
    fun copyFrom(d: LocalDate, m: Int) {
        val n = db.copyMeal(d, m, date, meal)
        app.changed()
        say(if (n == 0) "Nothing in ${MEALS[m]}, ${dayLabel(d)}" else "Copied $n from ${MEALS[m]}, ${dayLabel(d)}")
    }
    var copyingFrom by remember { mutableStateOf(false) }
    var quickCalOpen by remember { mutableStateOf(false) }
    if (quickCalOpen) QuickCalDialog(onDismiss = { quickCalOpen = false }, onAdd = ::quickCal)
    if (copyingFrom) {
        CopyDialog("Copy to ${MEALS[meal]} from", withMeal = true, date = date.minusDays(1), meal = meal, onDismiss = {
            copyingFrom = false
        }, onCopy = ::copyFrom)
    }

    Scaffold(
        topBar = {
            if (recipe != null) {
                TopBar("Add to ${recipe.label}", onBack = { nav.pop() })
            } else {
                TopBar({
                    MealDayTitle(meal, date, onMeal = { s.meal = it }, onDate = {
                        s.date = it
                        app.day = it // the diary shows that day when the search closes
                    })
                }, onBack = { nav.pop() })
            }
        },
        snackbarHost = { SnackbarHost(snack, Modifier.imePadding()) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            OutlinedTextField(
                value = box,
                onValueChange = {
                    box = it
                    query = it
                },
                singleLine = true,
                placeholder = { Text("Search foods") },
                trailingIcon = {
                    ClearButton(box) {
                        box = ""
                        query = ""
                        focus.requestFocus()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus),
            )
            // One row filling the width: an icon and short labels, with less side padding than a button's default 24 dp.
            val tight = PaddingValues(horizontal = 8.dp)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scan() }, contentPadding = tight) {
                    Icon(AppIcons.Barcode, contentDescription = "Scan barcode")
                }
                if (recipe == null) {
                    OutlinedButton(onClick = { createFood(null) }, Modifier.weight(1f), contentPadding = tight) {
                        Text("New Food", maxLines = 1)
                    }
                    OutlinedButton(onClick = {
                        quickCalOpen = true
                    }, Modifier.weight(1f), contentPadding = tight) { Text("Quick Cal", maxLines = 1) }
                    OutlinedButton(onClick = { copyingFrom = true }, Modifier.weight(1f), contentPadding = tight) {
                        Text("Copy from…", maxLines = 1)
                    }
                }
            }
            val rows = remember(mine, dbFoods) {
                if (!typedText) {
                    // Most recent first, in the order first shown (see SearchScreen).
                    val fresh = searchOrder(mine, typed = false)
                    val byId = fresh.associateBy { it.id }
                    val ids = s.recentOrder.filter { it in byId } + fresh.take(RECENT).map { it.id }.filter { it !in s.recentOrder }
                    s.recentOrder = ids
                    ids.map { byId.getValue(it) }
                } else {
                    val known = mine.mapNotNull { (it.value as? Pick.Mine)?.food?.key }.toSet()
                    val fromDb = dbFoods.filter { it.key !in known }.mapIndexed { i, f ->
                        SearchItem<Pick>(Pick.Db(f), "d$i", f.name, f.brand, rankedPer100(f), dbOrder = i)
                    }
                    searchOrder(mine.map { it.copy(lastUsed = usedAtQuery[it.id] ?: 0) } + fromDb, typed = true)
                }
            }
            // A new search, or its database matches arriving, shows the top of the list, instead of following the row
            // that was on top to wherever it now ranks.
            val listState = rememberLazyListState()
            remember(query, dbFoods) { listState.requestScrollToItem(0) }
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                // One list without headings, saved meals and foods of every kind together (see searchOrder).
                items(rows, key = { it.id }) { row ->
                    when (val p = row.value) {
                        // Its + logs one serving (the whole meal); the row asks how many, as a food's asks for an amount.
                        is Pick.Meal -> p.meal.let { m ->
                            ListRow(m.name, m.items.joinToString { it.food.name }, fmt0(m.nutrients.kcal), onAdd = {
                                box = ""
                                db.logSavedMeal(m.id, date, meal)
                                app.changed()
                                say("Added ${m.name}")
                            }) { nav.push(Screen.MealQuantity(m, date, meal)) }
                        }
                        is Pick.Mine -> p.food.let { f ->
                            val e = amount(f).let { (servings, unit) ->
                                Entry(date = date, meal = meal, food = f, servings = servings, unit = unit)
                            }
                            val detail = if (f.id in last) e.quantityText else f.servingDesc
                            ListRow(
                                f.name,
                                listOf(f.brand, detail).filter { it.isNotEmpty() }.joinToString(" · "),
                                fmt0(e.nutrients.kcal),
                                onAdd = { quickAdd(f) },
                            ) { choose(f) }
                        }
                        is Pick.Db -> FoodRow(p.food, onAdd = { quickAdd(p.food) }) { choose(p.food) }
                    }
                }
                if (typed.isNotEmpty()) {
                    if (typedFood != null) {
                        item { FoodRow(typedFood, onAdd = { quickAdd(typedFood) }) { choose(typedFood) } }
                    } else {
                        item {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text(
                                    "No food with barcode ${typed.first()}." + if (app.foodDb.available) "" else "\n\n${app.foodDb.error}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { createFood(typed.first()) }) {
                                    Text("Create food")
                                }
                            }
                        }
                    }
                } else if (query.isNotBlank()) {
                    if (!app.foodDb.available) {
                        item {
                            Text(app.foodDb.error ?: "", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (app.foodDb.available && rows.none { it.value is Pick.Db }) {
                        item {
                            Text("No matches", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // For a food no database has; also when the matches are not it.
                    item {
                        TextButton(onClick = {
                            if (db.setting(WEB_SEARCH_HELP_HIDDEN) == null) webHelp = true else searchWeb()
                        }, Modifier.padding(horizontal = 8.dp)) {
                            Text("Search the web for \"${query.trim()}\"")
                        }
                    }
                    item {
                        TextButton(onClick = { createFood(null, photograph = true) }, Modifier.padding(horizontal = 8.dp)) {
                            Text("Photograph the label")
                        }
                    }
                } else if (rows.isEmpty()) {
                    item {
                        Text(
                            "Type to search the food database.",
                            Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * "Add to [meal] [date]", where the meal and the day each look like a menu button: tapping the meal offers the
 * other meals, and tapping the day opens the calendar. Foods added afterwards go to the one picked.
 */
@Composable
private fun MealDayTitle(meal: Int, date: LocalDate, onMeal: (Int) -> Unit, onDate: (LocalDate) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    if (picking) DayPickerDialog(date, { picking = false }, onDate)
    val base = LocalTextStyle.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints {
        // The size of other titles if the whole title fits on the line, else the largest that fits, down to 14 sp
        // (then the meal and the day are cut short with an ellipsis).
        val (style, fits) = remember(meal, date, base, constraints.maxWidth) {
            val icons = with(density) { (24.dp * 2 + 8.dp).roundToPx() } // the two ▾ and the space between
            fun width(st: TextStyle) =
                listOf("Add to ", MEALS[meal], dayLabel(date)).sumOf { measurer.measure(it, st, maxLines = 1).size.width }
            val sizes = generateSequence(base.fontSize.value) { it - 1 }.takeWhile { it >= 14 }.map { base.copy(fontSize = it.sp) }
            sizes.firstOrNull { width(it) + icons <= constraints.maxWidth }?.let { it to true } ?: (sizes.last() to false)
        }
        ProvideTextStyle(style) {
            // For tests and screen readers, the whole title in one.
            Row(
                Modifier.semantics { contentDescription = "Add to ${MEALS[meal]}, ${dayLabel(date)}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Add to ", maxLines = 1)
                // Cut short, the meal and the day share the line equally.
                val share = if (fits) Modifier else Modifier.weight(1f, fill = false)
                Box(share) {
                    TitleChoice(MEALS[meal], "Change meal") { choosing = true }
                    DropdownMenu(choosing, { choosing = false }) {
                        MEALS.forEachIndexed { i, name ->
                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                choosing = false
                                onMeal(i)
                            })
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(share) { TitleChoice(dayLabel(date), "Change day") { picking = true } }
            }
        }
    }
}

/** Part of a title that opens a choice: in the accent color, with a ▾ that stays when the text is cut short. */
@Composable
private fun TitleChoice(text: String, description: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(MaterialTheme.shapes.small).clickable(onClickLabel = description, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f, fill = false),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(AppIcons.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** The setting that is set once the user asked not to see [WebSearchHelp] again. */
private const val WEB_SEARCH_HELP_HIDDEN = "web_search_help_hidden"

/** What to do after "Search the web" opens Google; [onGo] gets whether not to show this again. */
@Composable
private fun WebSearchHelp(onDismiss: () -> Unit, onGo: (Boolean) -> Unit) {
    var hide by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Search the web") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Google opens in your browser, asking for this food's nutrition as JSON, and \"New food\" opens here.",
                )
                Text("1. Find the JSON in Google's AI Overview. If there is none, tap the \"AI Mode\" tab.")
                Text(
                    buildAnnotatedString {
                        append("2. Check the answer against its source, then tap the JSON text box's copy (")
                        appendInlineContent("copy", "copy icon")
                        append(") button.")
                    },
                    inlineContent = mapOf(
                        "copy" to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
                            Icon(AppIcons.ContentCopy, contentDescription = null)
                        },
                    ),
                )
                Text("3. Come back here and tap \"Paste food JSON\". Check the form, then save.")
                // The whole row toggles it, as a checkbox's label does.
                Row(Modifier.toggleable(hide, role = Role.Checkbox) { hide = it }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(hide, null)
                    Spacer(Modifier.width(4.dp))
                    Text("Don't show this again")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onGo(hide) }) { Text("Search") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun FoodRow(f: Food, onAdd: (() -> Unit)? = null, onClick: () -> Unit) {
    ListRow(
        f.name,
        listOf(f.brand, f.servingDesc).filter {
            it.isNotEmpty()
        }.joinToString(" · "),
        fmt0(f.per.kcal),
        onAdd = onAdd,
        onClick = onClick,
    )
}

/** Asks for a number of calories, and nothing else, to log as [GENERIC]. */
@Composable
private fun QuickCalDialog(onDismiss: () -> Unit, onAdd: (Double) -> Unit) {
    var text by remember { mutableStateOf("") }
    val kcal = text.toNumber()?.takeIf { it > 0 }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quick Cal") },
        text = { NumberField("Calories", text, { text = it }, Modifier.focusRequester(focus), suffix = "kcal") },
        confirmButton = {
            TextButton(enabled = kcal != null, onClick = {
                onAdd(kcal!!)
                onDismiss()
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
