package org.fischman.nomlog.ui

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.App
import org.fischman.nomlog.Entry
import org.fischman.nomlog.Food
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.Screen
import org.fischman.nomlog.UserDb
import org.fischman.nomlog.fmt
import org.fischman.nomlog.fmt0
import org.fischman.nomlog.recipeFood
import org.fischman.nomlog.toNumber
import java.time.LocalDate

/**
 * A recipe being made or edited. It lives in its screen's [Screen.RecipeEdit], not in the composition, so that it
 * survives the trips to the food search and the amount screen that add and change its ingredients.
 */
class RecipeDraft(val recipe: UserDb.Recipe?) {
    var name by mutableStateOf(recipe?.food?.name ?: "")
    var servings by mutableStateOf(recipe?.servings?.let { fmt(it) } ?: "1")
    val items = mutableStateListOf<Entry>().apply { recipe?.items?.let { addAll(it) } }

    /** The recipe as a food, as it would be saved. */
    fun food(): Food? = (servings.toNumber()?.takeIf { it > 0 })?.let {
        recipeFood(recipe?.food ?: Food(name = "", servingDesc = "", per = Nutrients()), it, items).copy(name = name.trim())
    }

    /** What the food search for an ingredient calls the recipe. */
    val label get() = name.trim().ifEmpty { "recipe" }
}

/**
 * Makes or edits a recipe: a name, the number of servings it makes, and its ingredients, each a food and an amount.
 * Saved, it is a custom food whose serving is its share of the ingredients (see [recipeFood]).
 */
@Composable
fun RecipeScreen(app: App, nav: Nav, draft: RecipeDraft) {
    val existing = draft.recipe?.food
    val food = draft.food()
    val valid = draft.name.isNotBlank() && food != null && draft.items.isNotEmpty()
    Scaffold(topBar = {
        TopBar(if (existing == null) "New recipe" else "Edit recipe", onBack = { nav.pop() }, actions = {
            if (existing != null) {
                TextButton(onClick = {
                    app.deleted(existing.name, app.userDb.hideFood(existing.id))
                    nav.pop()
                }) { Text("Delete") }
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    draft.name,
                    { draft.name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    keyboardOptions = TITLE_CASE,
                    modifier = Modifier.fillMaxWidth(),
                )
                NumberField("Servings it makes", draft.servings, { draft.servings = it }, Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Ingredients", Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp))
                Button(enabled = valid, onClick = {
                    app.userDb.saveRecipe(food!!, draft.servings.toNumber()!!, draft.items.toList())
                    app.changed()
                    nav.pop()
                }) { Text("Save") }
            }
            if (draft.items.isEmpty()) {
                Text("None yet.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            draft.items.forEachIndexed { i, e ->
                ListRow(e.food.name, e.quantityText, fmt0(e.nutrients.kcal)) {
                    nav.push(Screen.Quantity(e.food, e.servings, e.unit, null, LocalDate.now(), 0, draft, i))
                }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { nav.push(Screen.Search(LocalDate.now(), 0, draft)) }) { Text("Add ingredient") }
                if (food != null && draft.items.isNotEmpty()) {
                    Text("Per serving: ${fmt0(food.per.kcal)} kcal", style = MaterialTheme.typography.titleMedium)
                    Text(macroLine(food.per))
                    food.servingAmount?.let { Text("A serving weighs ${fmt(it)} ${food.servingUnit}.") }
                }
            }
        }
    }
}
