package org.fischman.m2fp

import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private lateinit var app: App
    private lateinit var dir: File
    private val day = LocalDate.of(2026, 11, 26)
    private val oats = Food(name = "Oats", servingDesc = "1/2 cup (40 g)", servingAmount = 40.0, per = Nutrients(150.0, 27.0, 3.0, 5.0, 0.0))

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        dir = Files.createTempDirectory("m2fp-backup").toFile()
    }

    @After
    fun tearDown() { dir.deleteRecursively() }

    private fun newDb() = UserDb(app, null)

    @Test
    fun writesAndRestores() {
        val db = newDb()
        val backup = Backup(db, dir) { true }
        // Nothing changed yet: nothing to write.
        assertNull(backup.write())
        assertFalse(backup.file.exists())
        db.addEntry(day, 0, oats, 2.0, false)
        db.setSetting("hc_token", "t")
        db.modified = 1000
        assertNull(backup.write())
        assertEquals(1000L, backup.fileModified())
        assertNull(backup.restoreIfNewer())

        // A reinstall: an empty database takes the backup, minus the Health Connect token.
        val fresh = newDb()
        assertTrue(Backup(fresh, dir) { true }.restoreIfNewer()!!.startsWith("Restored"))
        assertEquals(listOf("Oats"), fresh.entries(day).map { it.food.name })
        assertEquals(1000L, fresh.modified)
        assertNull(fresh.setting("hc_token"))

        // Data older than the backup (an Auto Backup restore) is replaced; newer data is kept and written out.
        val older = newDb().apply { modified = 500 }
        assertTrue(Backup(older, dir) { true }.restoreIfNewer() != null)
        assertEquals(1, older.entries(day).size)
        val newer = newDb().apply { modified = 2000 }
        assertNull(Backup(newer, dir) { true }.restoreIfNewer())
        assertEquals(0, newer.entries(day).size)
        assertNull(Backup(newer, dir) { true }.write())
        assertEquals(2000L, backup.fileModified())
    }

    @Test
    fun keepsEarlierDays() {
        val db = newDb()
        val backup = Backup(db, dir) { true }
        for (i in 1..10) {
            db.modified = i.toLong()
            assertNull(backup.write())
            // Pretend each backup was written on an earlier day than the next.
            backup.file.setLastModified(System.currentTimeMillis() - (11 - i) * 86_400_000L)
        }
        val names = dir.list()!!.sorted()
        assertEquals(Backup.KEEP + 1, names.size)
        assertEquals(10L, backup.fileModified())
        assertTrue(names.toString(), names.first().matches(Regex("m2fp-backup-\\d{4}-\\d\\d-\\d\\d\\.json")))
    }

    @Test
    fun doesNothingWithoutFileAccess() {
        val db = newDb().apply { modified = 5 }
        assertNull(Backup(db, dir) { false }.write())
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    /** A barcode drawn into a grey image with a margin, bars vertical or (turned) horizontal. */
    private fun image(code: String, format: BarcodeFormat, turned: Boolean): Triple<ByteArray, Int, Int> {
        val m = MultiFormatWriter().encode(code, format, 300, 80)
        val (w, h) = if (turned) 200 to 400 else 400 to 200
        val y = ByteArray(w * h) { 200.toByte() }
        for (r in 0 until m.height) for (c in 0 until m.width) if (m.get(c, r)) {
            if (turned) y[(c + 50) * w + (r + 60)] = 20 else y[(r + 60) * w + (c + 50)] = 20
        }
        return Triple(y, w, h)
    }

    @Test
    fun decodesBarcodes() {
        val d = BarcodeDecoder()
        for (turned in listOf(false, true)) {
            image("016000275287", BarcodeFormat.UPC_A, turned).let { (y, w, h) -> assertEquals(16000275287L, d.decode(y, w, h)) }
            image("5449000000996", BarcodeFormat.EAN_13, turned).let { (y, w, h) -> assertEquals(5449000000996L, d.decode(y, w, h)) }
            image("96385074", BarcodeFormat.EAN_8, turned).let { (y, w, h) -> assertEquals(96385074L, d.decode(y, w, h)) }
            // UPC-E 01234565 is UPC-A 012345000065.
            image("01234565", BarcodeFormat.UPC_E, turned).let { (y, w, h) -> assertEquals(12345000065L, d.decode(y, w, h)) }
        }
        assertNull(d.decode(ByteArray(400 * 200) { 128.toByte() }, 400, 200))
    }
}
