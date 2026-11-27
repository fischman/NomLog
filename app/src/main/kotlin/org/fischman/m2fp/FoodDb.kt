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

    /** False for a database built before fat kinds and cholesterol were added. */
    var hasFatDetail = false
        private set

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
            hasFatDetail = d.rawQuery("PRAGMA table_info(foods)", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(1) else null }.any { it == "sat_g" }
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
        // Nutrients the source does not give are NULL, which reads as 0.
        val per100 = Nutrients(c.getDouble(5) / 10, c.getDouble(6) / 10, c.getDouble(7) / 10, c.getDouble(8) / 10, c.getDouble(9),
            c.getDouble(10) / 10, c.getDouble(11) / 10, c.getDouble(12) / 10, c.getDouble(13) / 10, c.getDouble(14))
        return if (qty == null || qty <= 0) {
            Food(name = c.getString(0), brand = c.getString(1) ?: "", servingDesc = "100 g/ml", servingAmount = 100.0,
                servingUnit = unit, per = per100, per100 = true)
        } else {
            Food(name = c.getString(0), brand = c.getString(1) ?: "", servingDesc = c.getString(4) ?: "${fmt(qty)} $unit",
                servingAmount = qty, servingUnit = unit, per = per100 * (qty / 100))
        }
    }

    /** Foods matching every word of [query], in the database's display-rank order. Call off the main thread. */
    @Synchronized
    fun search(query: String, limit: Int = 50): List<Food> {
        // Not there yet? It may have been pushed since the last look.
        val d = db ?: run { open(); db } ?: return emptyList()
        val fts = ftsQuery(query) ?: return emptyList()
        return d.rawQuery("$select JOIN foods_fts ON foods_fts.docid = f.id WHERE foods_fts MATCH ? ORDER BY foods_fts.docid LIMIT $limit",
            arrayOf(fts)).use { c -> List(c.count) { c.moveToPosition(it); food(c) } }
    }

    @Synchronized
    fun byBarcode(barcode: Long): Food? {
        val d = db ?: run { open(); db } ?: return null
        return d.rawQuery("$select JOIN barcodes b ON b.food_id = f.id WHERE b.barcode = ?", arrayOf(barcode.toString())).use {
            if (it.moveToFirst()) food(it).copy(barcode = barcode) else null
        }
    }

    private val select
        get() = "SELECT f.name, (SELECT name FROM brands WHERE id = f.brand_id), f.serving_qty, f.serving_unit, " +
            "f.serving_text, f.kcal, f.carb_g, f.fat_g, f.protein_g, f.sodium_mg, " +
            (if (hasFatDetail) "f.sat_g, f.trans_g, f.poly_g, f.mono_g, f.chol_mg" else "0, 0, 0, 0, 0") + " FROM foods f"

    companion object {
        const val NAME = "foods.sqlite"
    }
}
