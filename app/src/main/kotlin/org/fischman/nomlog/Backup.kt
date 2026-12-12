package org.fischman.nomlog

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The folder the backup file lives in. Every operation throws if it fails. */
interface BackupFolder {
    class Entry(val name: String, val modified: Long, val size: Long)

    /** The folder's name, for messages. */
    val label: String
    fun list(): List<Entry>

    /** The first [limit] bytes of a file, as text. */
    fun read(name: String, limit: Int = Int.MAX_VALUE): String

    /** Creates or replaces a file. */
    fun write(name: String, text: String)
    fun rename(from: String, to: String)
    fun delete(name: String)
}

/**
 * A folder the user picked in the system's folder picker. The app can use that folder and nothing else in shared
 * storage, and needs no storage permission for it.
 */
class TreeFolder(context: Context, private val tree: Uri) : BackupFolder {
    private val resolver = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(tree)
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)

    // The id of a folder in the phone's own storage is "primary:" and its path.
    override val label: String get() = rootId.substringAfter(':')

    private fun children(): List<Pair<BackupFolder.Entry, Uri>> = resolver.query(
        DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId),
        arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE),
        null,
        null,
        null,
    )?.use { c ->
        List(c.count) {
            c.moveToPosition(it)
            BackupFolder.Entry(c.getString(1), c.getLong(2), c.getLong(3)) to
                DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
    } ?: throw IOException("cannot list $label")

    private fun find(name: String): Uri? = children().firstOrNull { it.first.name == name }?.second
    private fun uri(name: String): Uri = find(name) ?: throw IOException("no $name in $label")

    override fun list() = children().map { it.first }

    override fun read(name: String, limit: Int): String =
        (resolver.openInputStream(uri(name)) ?: throw IOException("cannot open $name")).use { it.readNBytes(limit).decodeToString() }

    override fun write(name: String, text: String) {
        // This type, because for any other the system may append the type's extension to the name.
        val uri = find(name) ?: DocumentsContract.createDocument(resolver, root, "application/octet-stream", name)
            ?: throw IOException("could not create $name")
        (resolver.openOutputStream(uri, "wt") ?: throw IOException("cannot write $name")).use { it.write(text.toByteArray()) }
    }

    override fun rename(from: String, to: String) {
        DocumentsContract.renameDocument(resolver, uri(from), to) ?: throw IOException("could not rename $from")
    }

    override fun delete(name: String) {
        if (!DocumentsContract.deleteDocument(resolver, uri(name))) throw IOException("could not delete $name")
    }
}

/**
 * A copy of all user data (the export JSON) kept in a folder in shared storage, where it survives uninstalling the
 * app. It is written when the app goes to the background after a change, and read back when it is newer than the
 * app's own data: after a reinstall, or after Android restored an older Auto Backup. The user picks the folder, and
 * picks it again after a reinstall, because Android drops the app's access to it on uninstall.
 */
class Backup(
    private val db: UserDb,
    /** The folder to use, or null while the user has not picked one. */
    val folder: () -> BackupFolder?,
) {
    /** When the data in the backup file was last changed, or null if there is no readable backup. */
    fun fileModified(f: BackupFolder? = folder()): Long? = try {
        // The stamp is near the start of the file (see ExportImport.export); no need to parse all of it.
        Regex("\"modified\":\\s*(\\d+)").find(f!!.read(NAME, 512))?.groupValues?.get(1)?.toLong()
    } catch (e: Exception) {
        null
    }

    /** The export format version of the backup file, or null if there is no readable backup. */
    fun fileVersion(f: BackupFolder? = folder()): Int? = try {
        // Near the start of the file, as the stamp.
        Regex("\"version\":\\s*(\\d+)").find(f!!.read(NAME, 512))?.groupValues?.get(1)?.toInt()
    } catch (e: Exception) {
        null
    }

    /**
     * A message if the backup file was written by a newer NomLog, in a format this one cannot read; else null. The
     * app must then change nothing, so that it does not overwrite that data with its own older data.
     */
    fun tooNew(f: BackupFolder? = folder()): String? {
        val v = fileVersion(f)?.takeIf { it > ExportImport.VERSION } ?: return null
        return "The local copy ${f!!.label}/$NAME was written by a newer NomLog (data format $v; this one reads " +
            "format ${ExportImport.VERSION}). Update NomLog to use it. NomLog closes now, without changing anything."
    }

    /** Replaces the app's data with the backup file's if that is newer. Returns a message if it did, or failed. */
    fun restoreIfNewer(): String? {
        val f = folder() ?: return null
        if (tooNew(f) != null) return null
        val stamp = fileModified(f) ?: return null
        if (stamp <= db.modified) return null
        return try {
            ExportImport.import(db, f.read(NAME), replace = true)
            "Restored data from the local copy ${f.label}/$NAME"
        } catch (e: Exception) {
            "Could not restore from the local copy ${f.label}/$NAME: ${e.message}"
        }
    }

    /** Writes the backup file if the data changed since it was written. Returns an error, if any. */
    @Synchronized
    fun write(): String? {
        val f = folder() ?: return null
        tooNew(f)?.let { return it }
        // A database nothing was ever changed in has nothing to save, and must not replace a backup.
        if (db.modified == 0L || fileModified(f) == db.modified) return null
        return try {
            f.write(TMP, ExportImport.export(db))
            rotate(f)
            f.rename(TMP, NAME)
            null
        } catch (e: Exception) {
            "Writing the local copy ${f.label}/$NAME failed: ${e.message}"
        }
    }

    /**
     * Makes room for a new backup file: the current one becomes the copy of its day if it was written on an earlier
     * day, and goes otherwise. Keeps such copies for the [KEEP] most recent days.
     */
    private fun rotate(f: BackupFolder) {
        val files = f.list()
        val current = files.firstOrNull { it.name == NAME }
        if (current != null) {
            val day = Instant.ofEpochMilli(current.modified).atZone(ZoneId.systemDefault()).toLocalDate()
            val copy = "$STEM-$day.json"
            if (day < LocalDate.now()) {
                if (files.any { it.name == copy }) f.delete(copy)
                f.rename(NAME, copy)
            } else {
                f.delete(NAME)
            }
        }
        f.list().map { it.name }.filter { DATED.matches(it) }.sortedDescending().drop(KEEP).forEach { f.delete(it) }
    }

    companion object {
        /**
         * "nomlog-backup", or "nomlog-local-backup" for the local builds, so that each app only ever reads its own
         * backup files, even if both use the same folder.
         */
        val STEM = BuildConfig.APPLICATION_ID.removePrefix("org.fischman.").replace('.', '-') + "-backup"
        val NAME = "$STEM.json"
        val TMP = "$NAME.tmp"
        const val KEEP = 7
        val DATED = Regex("${Regex.escape(STEM)}-\\d{4}-\\d\\d-\\d\\d\\.json")
    }
}
