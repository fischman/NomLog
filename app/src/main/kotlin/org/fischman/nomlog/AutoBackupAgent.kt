package org.fischman.nomlog

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File

/**
 * Android's Auto Backup, unchanged, with a note taken of each run for the Debug sync screen. Android gives an app
 * no way to ask when it was last backed up or whether the upload succeeded; what this agent sees is when Android
 * collected the app's data, and when it restored it.
 *
 * Android runs this in a process without [App], so it uses nothing but the context.
 */
class AutoBackupAgent : BackupAgent() {
    // Key-value backup, which fullBackupOnly turns off: Android should never call these. If it does, the call is
    // noted for the Debug sync screen.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) {
        unexpected("onBackup")
    }

    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) {
        unexpected("onRestore")
    }

    private fun unexpected(call: String) {
        Log.w("nomlog", "AutoBackupAgent.$call called, though fullBackupOnly is set")
        AutoBackupStatus(this).set("unexpected", "${System.currentTimeMillis()}|$call")
    }

    override fun onFullBackup(data: FullBackupDataOutput) {
        val status = AutoBackupStatus(this)
        val kind = if (data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0) {
            "transfer to another device"
        } else {
            "backup" + if (data.transportFlags and FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED != 0) ", encrypted on the device" else ""
        }
        try {
            super.onFullBackup(data)
            status.set("collected", "${System.currentTimeMillis()}|$kind|${getDatabasePath(UserDb.NAME).length()}|${data.quota}")
            status.set("failed", null)
        } catch (e: Exception) {
            status.set("failed", "${System.currentTimeMillis()}|$kind|$e")
            throw e
        }
    }

    override fun onQuotaExceeded(backupDataBytes: Long, quotaBytes: Long) {
        AutoBackupStatus(this).set("quota", "${System.currentTimeMillis()}|$backupDataBytes|$quotaBytes")
    }

    override fun onRestoreFinished() {
        AutoBackupStatus(this).set("restored", System.currentTimeMillis().toString())
    }
}

/** What [AutoBackupAgent] noted, in a file outside Auto Backup (a restore must not bring back old notes). */
class AutoBackupStatus(context: Context) {
    private val file = File(context.noBackupFilesDir, "auto-backup-status.txt")

    private fun all(): Map<String, String> = try {
        file.readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    } catch (e: Exception) {
        emptyMap()
    }

    fun get(key: String): List<String>? = all()[key]?.split('|')

    fun set(key: String, value: String?) {
        val m = all().toMutableMap()
        if (value == null) m.remove(key) else m[key] = value.replace('\n', ' ')
        file.writeText(m.entries.joinToString("\n") { "${it.key}=${it.value}" })
    }
}
