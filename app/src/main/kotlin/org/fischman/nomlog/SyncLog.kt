package org.fischman.nomlog

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** What recent syncs did, line by line, for the Debug sync screen. Kept in a file outside Auto Backup. */
class SyncLog(private val file: File, private val keep: Int = 400) {
    @Synchronized
    fun add(lines: List<String>) {
        val stamp = LocalDateTime.now().format(STAMP)
        try {
            file.writeText((lines() + lines.map { "$stamp $it" }).takeLast(keep).joinToString("\n"))
        } catch (e: IOException) {
            // The log is an aid; sync goes on without it.
        }
    }

    fun lines(): List<String> = try {
        file.readLines()
    } catch (e: IOException) {
        emptyList()
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    }
}
