package org.fischman.nomlog

import android.content.ContentValues
import android.database.Cursor
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON export and import of all user data: {"format": "nomlog", "version": 4, "tables": {table: [row objects]}}.
 * Rows are the UserDb tables as stored. "modified" (optional) is when the data last changed. Version 4 added
 * food.package_amount; an import of version 3 leaves it unset.
 */
object ExportImport {
    const val VERSION = 4

    /** The oldest version [import] reads. */
    const val OLDEST = 3

    fun export(db: UserDb): String {
        val tables = JSONObject()
        for (t in UserDb.TABLES) {
            val rows = JSONArray()
            db.raw.rawQuery("SELECT * FROM $t", null).use { c ->
                while (c.moveToNext()) {
                    val o = JSONObject()
                    for (i in 0 until c.columnCount) {
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> o.put(c.getColumnName(i), JSONObject.NULL)
                            Cursor.FIELD_TYPE_INTEGER -> o.put(c.getColumnName(i), c.getLong(i))
                            Cursor.FIELD_TYPE_FLOAT -> o.put(c.getColumnName(i), c.getDouble(i))
                            else -> o.put(c.getColumnName(i), c.getString(i))
                        }
                    }
                    rows.put(o)
                }
            }
            tables.put(t, rows)
        }
        // "modified" goes before the tables: Backup reads it from the start of the file.
        return JSONObject().put("format", "nomlog").put("version", VERSION).put("modified", db.modified).put("tables", tables).toString(1)
    }

    private fun values(o: JSONObject, skip: Set<String> = emptySet()) = ContentValues().apply {
        for (k in o.keys()) {
            if (k in skip) continue
            when (val v = o.get(k)) {
                JSONObject.NULL -> putNull(k)
                is Int -> put(k, v.toLong())
                is Long -> put(k, v)
                is Number -> put(k, v.toDouble())
                else -> put(k, v.toString())
            }
        }
    }

    private fun rows(tables: JSONObject, t: String): List<JSONObject> =
        tables.optJSONArray(t)?.let { a -> List(a.length()) { a.getJSONObject(it) } } ?: emptyList()

    /**
     * Imports an export. [replace] discards all existing user data first. Otherwise the import is merged:
     * foods are matched by content, diary entries / exercises / saved meals that already exist are skipped, and
     * existing goals, settings and multipliers win over imported ones. Returns a summary; throws on a bad file.
     */
    fun import(db: UserDb, json: String, replace: Boolean): String {
        val root = JSONObject(json)
        require(root.optString("format") == "nomlog") { "Not a NomLog export" }
        require(root.optInt("version") in OLDEST..VERSION) {
            "Export is version ${root.optInt("version")}; this NomLog reads versions $OLDEST to $VERSION"
        }
        val tables = root.getJSONObject("tables")
        val d = db.raw
        val n = mutableMapOf<String, Int>()
        fun count(t: String) {
            n[t] = (n[t] ?: 0) + 1
        }
        d.beginTransaction()
        try {
            if (replace) {
                for (t in UserDb.TABLES.reversed()) d.delete(t, null, null)
                for (t in UserDb.TABLES) {
                    for (r in rows(tables, t)) {
                        d.insertOrThrow(t, null, values(r))
                        count(t)
                    }
                }
                // The Health Connect changes token is only good for the install that got it.
                d.delete("setting", "key = 'hc_token'", null)
            } else {
                for (r in rows(tables, "setting")) {
                    // A saved meal's last use goes with the meal, whose id here may differ (below).
                    if (r.getString("key").startsWith(UserDb.MEAL_USED)) continue
                    if (d.insertWithOnConflict("setting", null, values(r), android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                        count("setting")
                    }
                }
                for (t in listOf("goal", "multiplier")) {
                    for (r in rows(tables, t)) {
                        if (d.insertWithOnConflict(t, null, values(r), android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                            count(t)
                        }
                    }
                }
                // Imported food id -> local food id.
                val foodId = mutableMapOf<Long, Long>()
                // Imported foods that were not here: only those take their recipe from the import.
                val added = mutableSetOf<Long>()
                for (r in rows(tables, "food")) {
                    val local = d.rawQuery(
                        "SELECT id FROM food WHERE dedupe_key = ? AND custom = ? AND hidden = ? LIMIT 1",
                        arrayOf(r.getString("dedupe_key"), r.optInt("custom").toString(), r.optInt("hidden").toString()),
                    ).use {
                        if (it.moveToFirst()) it.getLong(0) else null
                    }
                    foodId[r.getLong("id")] = local ?: d.insertOrThrow("food", null, values(r, setOf("id"))).also {
                        count("food")
                        added += it
                    }
                }
                for (r in rows(tables, "entry")) {
                    val f = foodId[r.getLong("food_id")] ?: continue
                    val exists = d.rawQuery(
                        "SELECT 1 FROM entry WHERE date = ? AND meal = ? AND food_id = ? AND servings = ? LIMIT 1",
                        arrayOf(r.getString("date"), r.getInt("meal").toString(), f.toString(), r.getDouble("servings").toString()),
                    ).use {
                        it.moveToFirst()
                    }
                    if (exists) continue
                    d.insertOrThrow("entry", null, values(r, setOf("id")).apply { put("food_id", f) })
                    count("entry")
                }
                val mealId = mutableMapOf<Long, Long>()
                for (r in rows(tables, "saved_meal")) {
                    val exists = d.rawQuery("SELECT 1 FROM saved_meal WHERE name = ? LIMIT 1", arrayOf(r.getString("name"))).use {
                        it.moveToFirst()
                    }
                    if (exists) continue
                    mealId[r.getLong("id")] = d.insertOrThrow("saved_meal", null, values(r, setOf("id")))
                    count("saved_meal")
                }
                for (r in rows(tables, "setting")) {
                    val key = r.getString("key")
                    if (!key.startsWith(UserDb.MEAL_USED)) continue
                    val m = mealId[key.removePrefix(UserDb.MEAL_USED).toLongOrNull()] ?: continue
                    d.execSQL(
                        "INSERT OR REPLACE INTO setting(key, value) VALUES(?, ?)",
                        arrayOf("${UserDb.MEAL_USED}$m", r.getString("value")),
                    )
                }
                for (r in rows(tables, "saved_meal_item")) {
                    val m = mealId[r.getLong("meal_id")] ?: continue
                    val f = foodId[r.getLong("food_id")] ?: continue
                    d.insertOrThrow(
                        "saved_meal_item",
                        null,
                        values(r, setOf("id")).apply {
                            put("meal_id", m)
                            put("food_id", f)
                        },
                    )
                }
                for (r in rows(tables, "recipe")) {
                    val f = foodId[r.getLong("food_id")]?.takeIf { it in added } ?: continue
                    d.insertOrThrow("recipe", null, values(r).apply { put("food_id", f) })
                    count("recipe")
                }
                for (r in rows(tables, "recipe_item")) {
                    val recipe = foodId[r.getLong("recipe_id")]?.takeIf { it in added } ?: continue
                    val f = foodId[r.getLong("food_id")] ?: continue
                    d.insertOrThrow(
                        "recipe_item",
                        null,
                        values(r, setOf("id")).apply {
                            put("recipe_id", recipe)
                            put("food_id", f)
                        },
                    )
                }
                for (r in rows(tables, "exercise")) {
                    val hc = if (r.isNull("hc_id")) null else r.getString("hc_id")
                    val exists = if (hc != null) {
                        d.rawQuery("SELECT 1 FROM exercise WHERE hc_id = ? LIMIT 1", arrayOf(hc)).use { it.moveToFirst() }
                    } else {
                        d.rawQuery(
                            "SELECT 1 FROM exercise WHERE date = ? AND name = ? AND kcal = ? AND start_ms = ? LIMIT 1",
                            arrayOf(
                                r.getString("date"),
                                r.getString("name"),
                                r.getDouble("kcal").toString(),
                                r.optLong("start_ms").toString(),
                            ),
                        ).use {
                            it.moveToFirst()
                        }
                    }
                    if (exists) continue
                    d.insertOrThrow("exercise", null, values(r, setOf("id")))
                    count("exercise")
                }
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        return if (n.isEmpty()) "Nothing new to import" else "Imported " + n.entries.joinToString { "${it.value} ${it.key}" }
    }
}
