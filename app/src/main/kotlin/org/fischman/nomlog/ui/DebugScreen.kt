package org.fischman.nomlog.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.fischman.nomlog.App
import org.fischman.nomlog.AutoBackupStatus
import org.fischman.nomlog.Backup
import org.fischman.nomlog.Nav
import org.fischman.nomlog.UserDb
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val STAMP_LENGTH = 14 // "MM-dd HH:mm:ss"

private typealias Facts = List<Pair<String, String>>

private fun time(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

private fun time(ms: String): String = ms.toLongOrNull()?.let { time(it) } ?: ms

private fun size(bytes: Long): String = if (bytes < 1024 * 1024) "%.1f kB".format(bytes / 1024.0) else "%.1f MB".format(bytes / 1048576.0)

private fun size(bytes: String): String = bytes.toLongOrNull()?.let { size(it) } ?: bytes

/** What [org.fischman.nomlog.AutoBackupAgent] noted about Android's Auto Backup. */
private fun androidBackupFacts(app: App): Facts {
    val s = AutoBackupStatus(app)
    val out = mutableListOf<Pair<String, String>>()
    out += "Data last collected by Android" to (
        s.get("collected")?.takeIf { it.size == 4 }
            ?.let { "${time(it[0])} (${it[1]}); database ${size(it[2])}; quota ${size(it[3])}" } ?: "never since this install"
        )
    s.get("failed")?.let { out += "Last collection failed" to "${time(it[0])} (${it.getOrNull(1)}): ${it.drop(2).joinToString("|")}" }
    s.get("quota")?.takeIf { it.size == 3 }?.let { out += "Quota exceeded" to "${time(it[0])}: ${size(it[1])} of ${size(it[2])}" }
    out += "Last restore by Android" to (s.get("restored")?.let { time(it[0]) } ?: "none since this install")
    s.get("unexpected")?.takeIf { it.size == 2 }?.let { out += "Unexpected key-value backup call" to "${time(it[0])}: ${it[1]}" }
    return out
}

private fun backupFileFacts(app: App): Facts {
    val folder = app.backup.folder() ?: return listOf("Folder" to "none chosen")
    val out = mutableListOf("Folder" to folder.label)
    try {
        val files = folder.list()
        val file = files.firstOrNull { it.name == Backup.NAME }
        if (file != null) {
            out += "File" to "${Backup.NAME}, written ${time(file.modified)}; ${size(file.size)}"
            out += "Holds data as of" to (app.backup.fileModified(folder)?.let { time(it) } ?: "unreadable")
        } else {
            out += "File" to "none yet"
        }
        out += "Earlier days kept" to (
            files.map { it.name }.filter { Backup.DATED.matches(it) }.sorted()
                .joinToString { it.removePrefix("${Backup.STEM}-").removeSuffix(".json") }.ifEmpty { "none" }
            )
    } catch (e: Exception) {
        out += "Folder cannot be read" to e.toString()
    }
    app.backupNote?.let { out += "Note" to it }
    return out
}

private fun dataFacts(app: App): Facts = listOf(
    "Last changed" to (app.userDb.modified.takeIf { it > 0 }?.let { time(it) } ?: "never"),
    "Database size" to size(app.getDatabasePath(UserDb.NAME).length()),
)

/** Everything that helps to find out why exercise sync or a backup did not do what was expected. */
@Composable
fun DebugSyncScreen(app: App, nav: Nav) {
    var hours by remember { mutableStateOf("24") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var sync by remember { mutableStateOf<Facts>(emptyList()) }
    val state = app.syncState
    LaunchedEffect(state, refresh) { sync = app.health.status() }
    // Newest sync first; the lines of one sync (which share a time stamp) stay in order.
    val log = remember(state, refresh) {
        val syncs = mutableListOf<MutableList<String>>()
        for (line in app.syncLog.lines()) {
            if (syncs.lastOrNull()?.first()?.take(STAMP_LENGTH) == line.take(STAMP_LENGTH)) {
                syncs.last() += line
            } else {
                syncs += mutableListOf(line)
            }
        }
        syncs.asReversed().flatten()
    }
    val sections = listOf(
        "Exercise sync (Health Connect)" to sync,
        "Android backup" to remember(refresh) { androidBackupFacts(app) },
        "Local copy" to remember(refresh) { backupFileFacts(app) },
        "Data in the app" to remember(refresh, app.dataVersion.intValue) { dataFacts(app) },
    )
    val clipboard = LocalClipboardManager.current
    val n = hours.toIntOrNull()?.takeIf { it > 0 }

    Scaffold(topBar = { TopBar("Debug sync", onBack = { nav.pop() }, actions = { AppMenu(nav) }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState())) {
            for ((title, facts) in sections) {
                SectionTitle(title)
                for ((label, value) in facts) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(value, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.bodyMedium)
                }
                if (title.startsWith("Exercise")) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Hours", hours, { hours = it }, Modifier.width(110.dp))
                        Button(enabled = n != null && !busy, onClick = {
                            busy = true
                            app.scope.launch {
                                try {
                                    app.health.sync(n)
                                } finally {
                                    busy = false
                                    refresh++
                                }
                            }
                        }) { Text("Sync last ${n ?: "…"} hours") }
                    }
                }
                if (title == "Android backup") {
                    Text(
                        "Android does not tell an app whether the data it collected was uploaded. " +
                            "Settings → System → Backup shows that.",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            SectionTitle("Sync log (newest sync first)")
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    clipboard.setText(
                        AnnotatedString(
                            sections.joinToString("\n\n") { (t, f) -> t + "\n" + f.joinToString("\n") { "${it.first}: ${it.second}" } } +
                                "\n\nSync log (oldest first)\n" + app.syncLog.lines().joinToString("\n"),
                        ),
                    )
                }) { Text("Copy all") }
                OutlinedButton(onClick = {
                    app.syncLog.clear()
                    refresh++
                }) { Text("Clear log") }
                OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
            }
            Text(
                "Syncs that found nothing new are not logged.",
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                if (log.isEmpty()) "Empty" else log.joinToString("\n"),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}
