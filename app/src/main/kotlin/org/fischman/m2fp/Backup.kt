package org.fischman.m2fp

import android.os.Environment
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A copy of all user data (the export JSON) kept in shared storage, where it survives uninstalling the app. It is
 * written when the app goes to the background after a change, and read back when it is newer than the app's own
 * data: after a reinstall, or after Android restored an older Auto Backup. Shared storage outside the media
 * collections needs the "All files access" permission, which the user grants in system settings.
 */
class Backup(
    private val db: UserDb,
    val dir: File = File(Environment.getExternalStorageDirectory(), "Documents/m2fp"),
    /** Whether the user granted "All files access". */
    // The check throws under Robolectric, which has no storage volumes.
    val allowed: () -> Boolean = { try { Environment.isExternalStorageManager() } catch (e: RuntimeException) { false } },
) {
    val file get() = File(dir, NAME)

    /** When the backup file's data was last changed, or null if there is no readable backup. */
    fun fileModified(): Long? = try {
        // The stamp is near the start of the file (see ExportImport.export); no need to parse all of it.
        val head = file.inputStream().use { it.readNBytes(512).decodeToString() }
        Regex("\"modified\":\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toLong()
    } catch (e: Exception) { null }

    /** Replaces the app's data with the backup file's if that is newer. Returns a message if it did, or failed. */
    fun restoreIfNewer(): String? {
        if (!allowed()) return null
        val stamp = fileModified() ?: return null
        if (stamp <= db.modified) return null
        return try {
            ExportImport.import(db, file.readText(), replace = true)
            "Restored data from ${file.path}"
        } catch (e: Exception) {
            "Could not restore from ${file.path}: ${e.message}"
        }
    }

    /** Writes the backup file if the data changed since it was written. Returns an error, if any. */
    @Synchronized
    fun write(): String? {
        // A database nothing was ever changed in has nothing to save, and must not replace a backup.
        if (!allowed() || db.modified == 0L || fileModified() == db.modified) return null
        return try {
            dir.mkdirs()
            val tmp = File(dir, "$NAME.tmp")
            tmp.writeText(ExportImport.export(db))
            rotate()
            check(tmp.renameTo(file)) { "could not rename ${tmp.name}" }
            null
        } catch (e: Exception) {
            "Backup to ${file.path} failed: ${e.message}"
        }
    }

    /** Keeps the last backup written on each earlier day, for the [KEEP] most recent such days. */
    private fun rotate() {
        if (!file.exists()) return
        val day = Instant.ofEpochMilli(file.lastModified()).atZone(ZoneId.systemDefault()).toLocalDate()
        if (day < LocalDate.now()) file.renameTo(File(dir, "m2fp-backup-$day.json"))
        dir.listFiles { f -> Regex("m2fp-backup-\\d{4}-\\d\\d-\\d\\d\\.json").matches(f.name) }
            ?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
    }

    companion object {
        const val NAME = "m2fp-backup.json"
        const val KEEP = 7
    }
}
