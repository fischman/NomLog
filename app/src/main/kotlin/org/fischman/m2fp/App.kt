package org.fischman.m2fp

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

    /** Whether the backup file can be written ("All files access" granted), and the last backup error or restore. */
    /** The last deletion, while its undo is on offer. */
    var undo: Undo? by mutableStateOf(null)

    var backupAllowed: Boolean by mutableStateOf(false)
    var backupNote: String? by mutableStateOf(null)

    override fun onCreate() {
        super.onCreate()
        userDb = UserDb(this)
        foodDb = FoodDb(this)
        syncLog = SyncLog(java.io.File(noBackupFilesDir, "sync-log.txt"))
        health = HealthSync(this)
        backup = Backup(userDb)
        checkBackup()
    }

    /** Call after every change to user data. */
    fun changed() {
        userDb.modified = System.currentTimeMillis()
        dataVersion.intValue++
    }

    /** Call after deleting something: [changed], and offers [restore] as an undo for a few seconds. */
    fun deleted(what: String, restore: () -> Unit) {
        changed()
        undo = Undo("Deleted $what", restore)
    }

    /** Picks up a backup file that is newer than the data here; see [Backup]. */
    fun checkBackup() {
        backupAllowed = backup.allowed()
        backup.restoreIfNewer()?.let { backupNote = it; dataVersion.intValue++ }
    }

    fun writeBackup() {
        backup.write()?.let { backupNote = it }
    }

    var weekEndDay: DayOfWeek
        get() = userDb.setting("week_end_day")?.toIntOrNull()?.let { DayOfWeek.of(it) } ?: DayOfWeek.SUNDAY
        set(v) {
            userDb.setSetting("week_end_day", v.value.toString())
            changed()
        }

    /** Burned calories counted for [e]: the reported figure times the user's multiplier. */
    fun burned(e: Exercise, rules: List<Multiplier> = userDb.multipliers()) = e.kcal * multiplierFor(e, rules)
}
