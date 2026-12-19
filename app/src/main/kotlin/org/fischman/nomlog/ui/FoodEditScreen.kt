package org.fischman.nomlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.fischman.nomlog.App
import org.fischman.nomlog.Food
import org.fischman.nomlog.FoodJson
import org.fischman.nomlog.Nav
import org.fischman.nomlog.Nutrients
import org.fischman.nomlog.Screen
import org.fischman.nomlog.barcodeText
import org.fischman.nomlog.fmt
import org.fischman.nomlog.toNumber

/**
 * Creates or edits a custom food. Values are per serving, as on a food label. A new food can be filled in from
 * photos of its package: the camera button sends them to Google Lens (see [LabelPhotos]), and its JSON answer is pasted.
 * Opened from a meal's search, a new food is also logged to that meal, one serving, and the diary shown.
 */
@Composable
fun FoodEditScreen(app: App, nav: Nav, s: Screen.FoodEdit) {
    val food = s.food
    val barcode = s.barcode
    val context = LocalContext.current
    val photos = remember { LabelPhotos(context) }
    var pasteError by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf(barcode ?: food?.barcode) }
    var more by remember { mutableStateOf(food?.per?.more ?: emptyMap()) }
    var name by remember { mutableStateOf(food?.name ?: "") }
    var brand by remember { mutableStateOf(food?.brand ?: "") }
    var servingDesc by remember { mutableStateOf(food?.servingDesc ?: "1 serving") }
    var amount by remember { mutableStateOf(food?.servingAmount?.let { fmt(it) } ?: "") }
    var unit by remember { mutableStateOf(food?.servingUnit ?: "g") }
    var pkg by remember { mutableStateOf(food?.packageAmount?.let { fmt(it) } ?: "") }
    var kcal by remember { mutableStateOf(food?.let { fmt(it.per.kcal) } ?: "") }
    var carb by remember { mutableStateOf(food?.let { fmt(it.per.carb) } ?: "") }
    var fat by remember { mutableStateOf(food?.let { fmt(it.per.fat) } ?: "") }
    var protein by remember { mutableStateOf(food?.let { fmt(it.per.protein) } ?: "") }
    var sodium by remember { mutableStateOf(food?.let { fmt(it.per.sodium) } ?: "") }
    var sat by remember { mutableStateOf(food?.let { fmt(it.per.satFat) } ?: "") }
    var trans by remember { mutableStateOf(food?.let { fmt(it.per.transFat) } ?: "") }
    var poly by remember { mutableStateOf(food?.let { fmt(it.per.polyFat) } ?: "") }
    var mono by remember { mutableStateOf(food?.let { fmt(it.per.monoFat) } ?: "") }
    var chol by remember { mutableStateOf(food?.let { fmt(it.per.cholesterol) } ?: "") }
    fun paste() {
        val text = photos.clipboardText()
        pasteError = if (text.isNullOrBlank()) {
            "The clipboard is empty"
        } else {
            try {
                val p = FoodJson.parse(text)
                name = p.name
                brand = p.brand
                servingDesc = p.serving
                amount = p.servingAmount?.let { fmt(it) } ?: ""
                unit = p.servingUnit
                kcal = fmt(p.per.kcal)
                carb = fmt(p.per.carb)
                fat = fmt(p.per.fat)
                protein = fmt(p.per.protein)
                sodium = fmt(p.per.sodium)
                sat = fmt(p.per.satFat)
                trans = fmt(p.per.transFat)
                poly = fmt(p.per.polyFat)
                mono = fmt(p.per.monoFat)
                chol = fmt(p.per.cholesterol)
                more = p.per.more
                if (code == null) code = p.barcode
                photos.discard()
                null
            } catch (e: IllegalArgumentException) {
                "Could not use the clipboard: ${e.message}"
            }
        }
    }
    val k = kcal.toNumber()
    val valid = name.isNotBlank() && servingDesc.isNotBlank() && k != null && k >= 0

    fun save() {
        val saved = Food(
            id = food?.id ?: 0, name = name.trim(), brand = brand.trim(), servingDesc = servingDesc.trim(),
            servingAmount = amount.toNumber()?.takeIf { it > 0 }, servingUnit = unit,
            per = Nutrients(
                k!!, carb.toNumber() ?: 0.0, fat.toNumber() ?: 0.0, protein.toNumber() ?: 0.0, sodium.toNumber() ?: 0.0,
                sat.toNumber() ?: 0.0, trans.toNumber() ?: 0.0, poly.toNumber() ?: 0.0, mono.toNumber() ?: 0.0,
                chol.toNumber() ?: 0.0,
                more,
            ),
            custom = true, barcode = code, packageAmount = pkg.toNumber()?.takeIf { it > 0 },
        )
        val id = app.userDb.saveCustomFood(saved)
        if (food == null && s.date != null && s.meal != null) {
            app.userDb.addEntry(s.date, s.meal, saved.copy(id = id), 1.0)
            app.changed()
            app.logged = "Added ${saved.name}"
            nav.pop()
        } else {
            app.changed()
            nav.pop()
        }
    }

    Scaffold(topBar = {
        TopBar(if (food == null) "New food" else "Edit food", onBack = { nav.pop() }, actions = {
            if (food != null) {
                TextButton(onClick = {
                    app.deleted(food.name, app.userDb.hideFood(food.id))
                    nav.pop()
                }) { Text("Delete") }
            } else {
                LabelPhotoButton(photos, startNow = s.photograph)
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Paste on the left for a new food, Save on the right (user, 2026-12-19).
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (food == null) {
                    // Google's answer, once the photos are sent: prominent then.
                    if (photos.sent) {
                        Button(onClick = ::paste) { Text("Paste food JSON") }
                    } else {
                        OutlinedButton(onClick = ::paste) { Text("Paste food JSON") }
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(enabled = valid, onClick = ::save) { Text("Save") }
            }
            pasteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(name, {
                name = it
            }, label = { Text("Name") }, singleLine = true, keyboardOptions = TITLE_CASE, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(brand, {
                brand = it
            }, label = { Text("Brand (optional)") }, singleLine = true, keyboardOptions = TITLE_CASE, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                servingDesc,
                { servingDesc = it },
                label = { Text("Serving, e.g. 1 cup") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Serving size (optional)", amount, { amount = it }, Modifier.weight(1f))
                FilterChip(selected = unit == "g", onClick = { unit = "g" }, label = { Text("g") })
                FilterChip(selected = unit == "ml", onClick = { unit = "ml" }, label = { Text("ml") })
            }
            // Offers an amount in packages when it holds more than one serving (F28).
            NumberField("Package size (optional)", pkg, { pkg = it }, Modifier.fillMaxWidth(), suffix = unit)
            Text("Per serving:")
            NumberField("Calories", kcal, { kcal = it }, Modifier.fillMaxWidth(), suffix = "kcal")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Carbs", carb, { carb = it }, Modifier.weight(1f), suffix = "g")
                NumberField("Fat", fat, { fat = it }, Modifier.weight(1f), suffix = "g")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Protein", protein, { protein = it }, Modifier.weight(1f), suffix = "g")
                NumberField("Sodium", sodium, { sodium = it }, Modifier.weight(1f), suffix = "mg")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Saturated fat", sat, { sat = it }, Modifier.weight(1f), suffix = "g")
                NumberField("Trans fat", trans, { trans = it }, Modifier.weight(1f), suffix = "g")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Polyunsat. fat", poly, { poly = it }, Modifier.weight(1f), suffix = "g")
                NumberField("Monounsat. fat", mono, { mono = it }, Modifier.weight(1f), suffix = "g")
            }
            NumberField("Cholesterol", chol, { chol = it }, Modifier.fillMaxWidth(), suffix = "mg")
            if (more.isNotEmpty()) Text("Also: " + moreLine(Nutrients(more = more)), style = MaterialTheme.typography.bodySmall)
            code?.let { Text("Barcode ${barcodeText(it)}") }
        }
    }
}
