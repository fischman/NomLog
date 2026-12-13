package org.fischman.nomlog

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.DayOfWeek
import java.time.LocalDate

class Undo(val message: String, val restore: () -> Unit)

class App : Application() {
    lateinit var userDb: UserDb
    lateinit var foodDb: FoodDb
    lateinit var health: HealthSync
    lateinit var backup: Backup
    lateinit var syncLog: SyncLog

    /** For work that must finish even if the screen that started it is left, such as a sync. */
    val scope = kotlinx.coroutines.MainScope()

    /** Bumped on every user-data change; screens read it so that they re-query. */
    val dataVersion = mutableIntStateOf(0)

    /** The day the diary shows. */
    var day: LocalDate by mutableStateOf(LocalDate.now())

    /** Health Connect sync status line. */
    var syncState: String by mutableStateOf("")

    /**
     * The weight the user gave for working out a Compendium activity's calories (X22), in kg, for this run of the
     * app only: never stored, as the weight for steps (X21).
     */
    var weightKg: Double? = null

    /** What a screen opened from a meal's search just logged, for the search to say when it is back. */
    var logged: String? by mutableStateOf(null)

    /** The last deletion, while its undo is on offer. */
    var undo: Undo? by mutableStateOf(null)

    /** The name of the folder the backup file goes to, or null while none is chosen; the last backup error or restore. */
    var backupFolderName: String? by mutableStateOf(null)
    var backupNote: String? by mutableStateOf(null)

    /** While the backup file is from a newer NomLog ([Backup.tooNew]): why the app shows nothing else and changes nothing. */
    var tooNew: String? by mutableStateOf(null)

    /** What [AutoBackupAgent] noted of a key-value backup call ([AutoBackupStatus] "unexpected"), or null. */
    var unexpectedBackupCall: List<String>? by mutableStateOf(null)

    override fun onCreate() {
        super.onCreate()
        userDb = UserDb(this)
        foodDb = FoodDb(this)
        Thread { org.fischman.nomlog.ui.LabelPhotos.deleteLeftovers(this) }.start()
        syncLog = SyncLog(java.io.File(noBackupFilesDir, "sync-log.txt"))
        health = HealthSync(this)
        backup = Backup(userDb, ::backupFolder)
        checkBackup()
    }

    /**
     * Call after every change to user data. The stamp only goes up, even if the clock is set back, so that a later
     * change always has a later stamp than the backup file written before it (see [Backup.restoreIfNewer]).
     */
    fun changed() {
        userDb.modified = maxOf(System.currentTimeMillis(), userDb.modified + 1)
        dataVersion.intValue++
    }

    /** Call after deleting something: [changed], and offers [restore] as an undo for a few seconds. */
    fun deleted(what: String, restore: () -> Unit) {
        changed()
        undo = Undo("Deleted $what", restore)
    }

    /**
     * Picks up a backup file that is newer than the data here (see [Backup]), and what [AutoBackupAgent] noted of a
     * key-value backup call (it runs in another process).
     */
    fun checkBackup() {
        backupFolderName = backupFolder()?.label
        unexpectedBackupCall = AutoBackupStatus(this).get("unexpected")
        tooNew = backup.tooNew()
        if (tooNew != null) return
        backup.restoreIfNewer()?.let {
            backupNote = it
            dataVersion.intValue++
        }
    }

    /** The folder the user picked for the backup file: the one folder this app holds a lasting grant for. */
    private fun backupFolder(): BackupFolder? = contentResolver.persistedUriPermissions.firstOrNull {
        it.isReadPermission && it.isWritePermission
    }?.let { TreeFolder(this, it.uri) }

    /** Takes the folder the user just picked: restores from it if it holds newer data, else writes the data to it. */
    fun useBackupFolder(tree: android.net.Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        for (p in contentResolver.persistedUriPermissions) if (p.uri != tree) contentResolver.releasePersistableUriPermission(p.uri, flags)
        contentResolver.takePersistableUriPermission(tree, flags)
        backupNote = null
        checkBackup()
        Thread { writeBackup() }.start()
    }

    /** Clears the note of a key-value backup call, once the user has seen it. */
    fun dismissUnexpectedBackupCall() {
        AutoBackupStatus(this).set("unexpected", null)
        unexpectedBackupCall = null
    }

    fun writeBackup() {
        backup.write()?.let { backupNote = it }
    }

    /**
     * The day the weekly view's weeks end on when the user picked a week by its last day there. Not stored: the
     * next start of the app goes back to [weekEndDay].
     */
    var pickedWeekEnd: DayOfWeek? by mutableStateOf(null)

    var weekEndDay: DayOfWeek
        get() = userDb.setting("week_end_day")?.toIntOrNull()?.let { DayOfWeek.of(it) } ?: DayOfWeek.SUNDAY
        set(v) {
            pickedWeekEnd = null
            userDb.setSetting("week_end_day", v.value.toString())
            changed()
        }

    /** Burned calories counted for [e]: the reported figure times the user's multiplier. */
    fun burned(e: Exercise, rules: List<Multiplier> = userDb.multipliers()) = e.kcal * multiplierFor(e, rules)
}
