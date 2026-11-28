package org.fischman.m2fp

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * The read-only food database built by tools/fooddb/build.py --index (schema: APP_SCHEMA there). It is not part
 * of the APK: tools/push-fooddb.sh pushes it to the app's external files directory, or the user loads it from a
 * file in Settings (copied to no-backup internal storage). Food ids change between builds, so nothing outside
 * this class holds on to them.
 */
class FoodDb(private val context: Context, /** For tests: the one file to use. */ private val only: File? = null) {
    private var db: SQLiteDatabase? = null
    var path: File? = null
        private set
    var error: String? = null
        private set
    var count: Long = 0
        private set

    val available get() = db != null

    /** The database's nutrients table, by id: the key of each nutrient in a food's packed nutrients, and its scale. */
    private var keys = emptyList<String>()
    private var scales = IntArray(0)

    val internalFile get() = File(context.noBackupFilesDir, NAME)
    val externalFile get() = context.getExternalFilesDir(null)?.let { File(it, NAME) }

    init {
        open()
    }

    /** (Re)opens the database: the internal copy if there is one, else the pushed one. */
    @Synchronized
    fun open() {
        db?.close()
        db = null
        count = 0
        val f = (only?.let { listOf(it) } ?: listOfNotNull(internalFile, externalFile)).firstOrNull { it.isFile }
        path = f
        if (f == null) {
            error = "Food database not found. Push it with tools/push-fooddb.sh, or load it from a file in Settings."
            return
        }
        try {
            val d = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            count = d.rawQuery("SELECT max(id) FROM foods", null).use { it.moveToFirst(); it.getLong(0) }
            d.rawQuery("SELECT docid FROM foods_fts WHERE foods_fts MATCH 'a*' LIMIT 1", null).use { it.moveToFirst() }
            val hasNutrients = d.rawQuery("SELECT 1 FROM sqlite_master WHERE name = 'nutrients'", null).use { it.moveToFirst() }
            if (!hasNutrients) {
                d.close()
                error = "The food database at ${f.path} was built by an older tools/fooddb. Rebuild it and push it again."
                return
            }
            d.rawQuery("SELECT key, scale FROM nutrients ORDER BY id", null).use { c ->
                keys = List(c.count) { c.moveToPosition(it); c.getString(0) }
                scales = IntArray(c.count) { c.moveToPosition(it); c.getInt(1) }
            }
            db = d
            error = null
        } catch (e: Exception) {
            error = "Food database at ${f.path} cannot be used: ${e.message}"
        }
    }

    private fun food(c: Cursor): Food {
        val qty = if (c.isNull(2)) null else c.getDouble(2) / 10
        val unit = if (c.isNull(3) || c.getInt(3) == 0) "g" else "ml"
        val per100 = unpackNutrients(c.getBlob(5), keys, scales)
        // Much of the database is in capitals throughout.
        val name = properCase(c.getString(0))
        val brand = properCase(c.getString(1) ?: "")
        return if (qty == null || qty <= 0) {
            Food(name = name, brand = brand, servingDesc = "100 g/ml", servingAmount = 100.0,
                servingUnit = unit, per = per100, per100 = true)
        } else {
            Food(name = name, brand = brand, servingDesc = c.getString(4) ?: "${fmt(qty)} $unit",
                servingAmount = qty, servingUnit = unit, per = per100 * (qty / 100))
        }
    }

    /** Foods matching every word of [query], in the database's display-rank order. Call off the main thread. */
    @Synchronized
    fun search(query: String, limit: Int = 50): List<Food> {
        // Not there yet? It may have been pushed since the last look.
        val d = db ?: run { open(); db } ?: return emptyList()
        val fts = ftsQuery(query) ?: return emptyList()
        return d.rawQuery("$SELECT JOIN foods_fts ON foods_fts.docid = f.id WHERE foods_fts MATCH ? ORDER BY foods_fts.docid LIMIT $limit",
            arrayOf(fts)).use { c -> List(c.count) { c.moveToPosition(it); food(c) } }
    }

    @Synchronized
    fun byBarcode(barcode: Long): Food? {
        val d = db ?: run { open(); db } ?: return null
        return d.rawQuery("$SELECT JOIN barcodes b ON b.food_id = f.id WHERE b.barcode = ?", arrayOf(barcode.toString())).use {
            if (it.moveToFirst()) food(it).copy(barcode = barcode) else null
        }
    }

    companion object {
        const val NAME = "foods.sqlite"
        private const val SELECT = "SELECT f.name, (SELECT name FROM brands WHERE id = f.brand_id), f.serving_qty, f.serving_unit, " +
            "f.serving_text, f.nutrients FROM foods f"
    }
}
