package org.fischman.nomlog

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Runs on the emulator, inside the app (see .headless-local/device-test.sh). */
@RunWith(AndroidJUnit4::class)
class BackupTest {
    private lateinit var app: App
    private lateinit var dir: File
    private val day = LocalDate.of(2026, 11, 26)
    private val oats =
        Food(name = "Oats", servingDesc = "1/2 cup (40 g)", servingAmount = 40.0, per = Nutrients(150.0, 27.0, 3.0, 5.0, 0.0))

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        dir = File(app.cacheDir, "backup-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun newDb() = UserDb(app, null)

    /** A key-value backup call that the agent noted shows in the diary until dismissed. */
    @Test
    fun unexpectedBackupCallIsShownUntilDismissed() {
        val status = AutoBackupStatus(app)
        try {
            status.set("unexpected", "1000|onBackup")
            app.checkBackup()
            assertEquals(listOf("1000", "onBackup"), app.unexpectedBackupCall)
            app.dismissUnexpectedBackupCall()
            assertNull(app.unexpectedBackupCall)
            assertNull(status.get("unexpected"))
        } finally {
            status.set("unexpected", null)
        }
    }

    @Test
    fun writesAndRestores() {
        val db = newDb()
        val backup = Backup(db) { FileFolder(dir) }
        // Nothing changed yet: nothing to write.
        assertNull(backup.write())
        assertFalse(File(dir, Backup.NAME).exists())
        db.addEntry(day, 0, oats, 2.0)
        db.setSetting("hc_token", "t")
        db.modified = 1000
        assertNull(backup.write())
        assertEquals(1000L, backup.fileModified())
        assertNull(backup.restoreIfNewer())

        // A reinstall: an empty database takes the backup, minus the Health Connect token.
        val fresh = newDb()
        assertTrue(Backup(fresh) { FileFolder(dir) }.restoreIfNewer()!!.startsWith("Restored"))
        assertEquals(listOf("Oats"), fresh.entries(day).map { it.food.name })
        assertEquals(1000L, fresh.modified)
        assertNull(fresh.setting("hc_token"))

        // Data older than the backup (an Auto Backup restore) is replaced; newer data is kept and written out.
        val older = newDb().apply { modified = 500 }
        assertTrue(Backup(older) { FileFolder(dir) }.restoreIfNewer() != null)
        assertEquals(1, older.entries(day).size)
        val newer = newDb().apply { modified = 2000 }
        assertNull(Backup(newer) { FileFolder(dir) }.restoreIfNewer())
        assertEquals(0, newer.entries(day).size)
        assertNull(Backup(newer) { FileFolder(dir) }.write())
        assertEquals(2000L, backup.fileModified())
    }

    /** A backup file from a newer NomLog is neither restored nor overwritten, and the app says so. */
    @Test
    fun leavesABackupFromANewerNomLogAlone() {
        val db = newDb()
        db.addEntry(day, 0, oats, 1.0)
        db.modified = 1000
        val file = File(dir, Backup.NAME)
        val newer = "{\"format\": \"nomlog\", \"version\": ${ExportImport.VERSION + 1}, \"modified\": 500, \"tables\": {}}"
        file.writeText(newer)
        val backup = Backup(db) { FileFolder(dir) }
        val message = backup.tooNew()!!
        assertTrue(message, message.contains("newer NomLog"))
        assertNull(backup.restoreIfNewer())
        assertEquals(message, backup.write())
        assertEquals(newer, file.readText())
        assertEquals(listOf(Backup.NAME), dir.list()!!.toList())
        // Its own format is not too new.
        db.modified = 2000
        file.delete()
        assertNull(backup.write())
        assertNull(backup.tooNew())
    }

    @Test
    fun keepsEarlierDays() {
        val db = newDb()
        val backup = Backup(db) { FileFolder(dir) }
        for (i in 1..10) {
            db.modified = i.toLong()
            assertNull(backup.write())
            // Pretend each backup was written on an earlier day than the next.
            File(dir, Backup.NAME).setLastModified(System.currentTimeMillis() - (11 - i) * 86_400_000L)
        }
        val names = dir.list()!!.sorted()
        assertEquals(Backup.KEEP + 1, names.size)
        assertEquals(10L, backup.fileModified())
        assertTrue(names.toString(), Backup.DATED.matches(names.first()))
    }

    @Test
    fun doesNothingWithoutAFolder() {
        val db = newDb().apply { modified = 5 }
        assertNull(Backup(db) { null }.write())
        assertNull(Backup(db) { null }.restoreIfNewer())
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }
}

/** A [BackupFolder] that is a plain directory, for these tests. */
class FileFolder(private val dir: File) : BackupFolder {
    override val label: String get() = dir.path
    override fun list() = (dir.listFiles() ?: throw IOException("cannot list $dir")).map {
        BackupFolder.Entry(it.name, it.lastModified(), it.length())
    }
    override fun read(name: String, limit: Int) = File(dir, name).inputStream().use { it.readNBytes(limit).decodeToString() }
    override fun write(name: String, text: String) = File(dir, name).writeText(text)
    override fun rename(from: String, to: String) {
        if (!File(dir, from).renameTo(File(dir, to))) throw IOException("could not rename $from")
    }
    override fun delete(name: String) {
        if (!File(dir, name).delete()) throw IOException("could not delete $name")
    }
}
