package org.fischman.nomlog

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import java.io.File

/**
 * The read-only food database built by fooddb/build.py (schema: APP_SCHEMA there). It ships inside
 * the APK as zstd-compressed chunks (fooddb/build.py, write_zdb), in an asset stored uncompressed (see
 * app/build.gradle.kts), and is read in place with androidx.sqlite's bundled SQLite through the [ApkZdb], which
 * decompresses the chunks SQLite reads: Android's own SQLite can only open a file of its own. Food ids change between
 * builds, so nothing stores them: [Food.dbId] lives only in memory.
 */
class FoodDb(
    private val context: Context,
    /** For tests: a database file to use instead of the APK's. */
    private val file: File? = null,
) {
    private var db: SQLiteConnection? = null
    var error: String? = null
        private set
    var count: Long = 0
        private set

    val available get() = db != null

    /** The database's nutrients table, by id: the key of each nutrient in a food's packed nutrients, and its scale. */
    private var keys = emptyList<String>()
    private var scales = IntArray(0)

    /** How the database's index holds serving words, for searches of it and of the user's own foods. */
    var serving = ServingSearch("", Int.MAX_VALUE, emptySet())
        private set

    init {
        open()
    }

    @Synchronized
    fun open() {
        db?.close()
        db = null
        count = 0
        val what = file?.path ?: "in the app"
        try {
            val d = if (file != null) {
                BundledSQLiteDriver().open(file.path)
            } else {
                val afd = try {
                    context.assets.openFd(NAME)
                } catch (e: java.io.FileNotFoundException) {
                    error = "This build of the app has no food database."
                    return
                }
                val uri = afd.use {
                    "file:${context.applicationInfo.sourceDir}?vfs=apkzdb&immutable=1&offset=${it.startOffset}&size=${it.length}"
                }
                ApkZdb.register()?.let {
                    error = "Food database cannot be read: $it"
                    return
                }
                BundledSQLiteDriver().open(uri, SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
            }
            try {
                count = d.prepare("SELECT max(id) FROM foods").use {
                    it.step()
                    it.getLong(0)
                }
                d.prepare("SELECT rowid FROM foods_fts WHERE foods_fts MATCH 'a*' LIMIT 1").use { it.step() }
                val hasTables = d.prepare(
                    "SELECT count(*) = 3 FROM sqlite_master WHERE name IN ('nutrients', 'serving_units', 'serving_search')",
                ).use { it.step() && it.getLong(0) == 1L }
                if (!hasTables) {
                    d.close()
                    error = "The food database ($what) was built by an older fooddb."
                    return
                }
                val k = mutableListOf<String>()
                val sc = mutableListOf<Int>()
                d.prepare("SELECT key, scale FROM nutrients ORDER BY id").use {
                    while (it.step()) {
                        k += it.getText(0)
                        sc += it.getInt(1)
                    }
                }
                keys = k
                scales = sc.toIntArray()
                val (mark, minLength) = d.prepare("SELECT mark, min_length FROM serving_search").use {
                    check(it.step()) { "no serving_search row" }
                    it.getText(0) to it.getInt(1)
                }
                // A mark a typed word could hold would let that word match serving words.
                check(mark.isNotEmpty() && searchWords(mark).isEmpty()) { "serving mark \"$mark\" can be typed" }
                serving = ServingSearch(
                    mark,
                    minLength,
                    buildSet { d.prepare("SELECT word FROM serving_units").use { while (it.step()) add(it.getText(0)) } },
                )
            } catch (e: Exception) {
                d.close()
                throw e
            }
            db = d
            error = null
        } catch (e: Exception) {
            error = "Food database ($what) cannot be used: ${e.message}"
        }
    }

    private fun food(c: SQLiteStatement): Food {
        val qty = if (c.isNull(2)) null else c.getDouble(2) / 10
        // A food without a serving size may have no unit: its values are per 100 g or 100 ml, not known which.
        val unit = if (c.isNull(3)) {
            null
        } else if (c.getInt(3) == 0) {
            "g"
        } else {
            "ml"
        }
        val per100 = unpackNutrients(c.getBlob(5), keys, scales)
        // Much of the database is in capitals throughout.
        val name = properCase(c.getText(0))
        val brand = properCase(if (c.isNull(1)) "" else c.getText(1))
        val food = if (qty == null || qty <= 0) {
            Food(
                name = name,
                brand = brand,
                servingDesc = if (unit == null) PER_100_ANY else "100 $unit",
                servingAmount = 100.0,
                servingUnit = unit ?: "g",
                per = per100,
                per100 = true,
            )
        } else {
            Food(
                name = name,
                brand = brand,
                servingDesc = if (c.isNull(4)) "${fmt(qty)} ${unit ?: "g"}" else c.getText(4),
                servingAmount = qty,
                servingUnit = unit ?: "g",
                per = per100 * (qty / 100),
            )
        }
        return food.copy(dbId = c.getLong(6), packageAmount = if (c.isNull(7)) null else c.getDouble(7) / 10)
    }

    /** Rows of [sql], with [args] bound to its parameters, as foods. */
    private fun foods(d: SQLiteConnection, sql: String, vararg args: String): List<Food> = d.prepare(sql).use { c ->
        args.forEachIndexed { i, a -> c.bindText(i + 1, a) }
        buildList { while (c.step()) add(food(c)) }
    }

    /** Foods matching every word of [query], in the database's display-rank order. Call off the main thread. */
    @Synchronized
    fun search(query: String, limit: Int = 50): List<Food> {
        val d = db ?: return emptyList()
        val fts = ftsQuery(query, serving) ?: return emptyList()
        return foods(
            d,
            "$SELECT JOIN foods_fts ON foods_fts.rowid = f.id WHERE foods_fts MATCH ? ORDER BY foods_fts.rowid LIMIT $limit",
            fts,
        )
    }

    @Synchronized
    fun byBarcode(barcode: Long): Food? {
        val d = db ?: return null
        return foods(
            d,
            "$SELECT JOIN barcodes b ON b.food_id = f.id WHERE b.barcode = ?",
            barcode.toString(),
        ).firstOrNull()?.copy(barcode = barcode)
    }

    /**
     * A food for a store item, from the foods with barcodes in [barcodes] (see storeItemBarcodes: the item's packages,
     * each its own barcode in the database), with [barcode]. Stores in other countries may use the same item number
     * for another food, so the name with the most barcodes wins; of its foods, one with a serving other than
     * 100 g/ml, then the one with the most barcodes.
     */
    @Synchronized
    fun byBarcodes(barcodes: LongRange, barcode: Long): Food? {
        val d = db ?: return null
        return foods(
            d,
            "$SELECT WHERE f.id = (SELECT id FROM (SELECT id, c, s, sum(c) OVER (PARTITION BY n) AS by_name FROM " +
                "(SELECT g.id, lower(g.name) AS n, coalesce(g.serving_qty, 1000) = 1000 AS s, count(*) AS c " +
                "FROM barcodes b JOIN foods g ON g.id = b.food_id WHERE b.barcode BETWEEN ? AND ? GROUP BY g.id)) " +
                "ORDER BY by_name DESC, s, c DESC, id LIMIT 1)",
            barcodes.first.toString(),
            barcodes.last.toString(),
        ).firstOrNull()?.copy(barcode = barcode)
    }

    /**
     * The barcodes of [food]: for a food-database food (by [Food.dbId], or else by its barcode), every barcode the
     * database has for it; for a custom food, its own. Ascending.
     */
    @Synchronized
    fun barcodes(food: Food): List<Long> {
        val own = listOfNotNull(food.barcode)
        val d = db ?: return own
        if (food.custom) return own
        val sql = if (food.dbId != null) {
            "SELECT barcode FROM barcodes WHERE food_id = ?"
        } else if (food.barcode != null) {
            "SELECT barcode FROM barcodes WHERE food_id = (SELECT food_id FROM barcodes WHERE barcode = ?)"
        } else {
            return own
        }
        val all = d.prepare(sql).use { c ->
            c.bindText(1, (food.dbId ?: food.barcode).toString())
            buildList { while (c.step()) add(c.getLong(0)) }
        }
        return (all + own).distinct().sorted()
    }

    companion object {
        const val NAME = "foods.zdb"

        private const val SELECT = "SELECT f.name, (SELECT name FROM brands WHERE id = f.brand_id), f.serving_qty, f.serving_unit, " +
            "f.serving_text, f.nutrients, f.id, f.package_qty FROM foods f"
    }
}
