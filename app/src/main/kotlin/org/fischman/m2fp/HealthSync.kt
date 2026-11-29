package org.fischman.m2fp

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Copies exercise sessions from Health Connect into the diary. After the first sync (which reads one day back)
 * it asks Health Connect for everything changed since the previous sync, using a changes token; if the token has
 * expired it reads sessions since the previous sync's time instead.
 *
 * An entry, once in the diary, stays until the user deletes it: a session deleted in Health Connect keeps its entry.
 *
 * Every sync that saw a session, a deletion or an error is written to [App.syncLog].
 */
class HealthSync(private val app: App) {
    val exercisePermission = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    val permissions = setOf(
        exercisePermission,
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
    ) + MOVEMENT.map { HealthPermission.getReadPermission(it) }
    private val mutex = Mutex()

    fun available() = HealthConnectClient.getSdkStatus(app) == HealthConnectClient.SDK_AVAILABLE

    /** Syncs. With [hours], reads every session of the last so many hours again instead of only what changed. */
    suspend fun sync(hours: Int? = null) = mutex.withLock {
        val notes = mutableListOf<String>()
        try {
            if (!available()) {
                app.syncState = "Health Connect is not available on this device"
                return@withLock
            }
            val client = HealthConnectClient.getOrCreate(app)
            if (exercisePermission !in client.permissionController.getGrantedPermissions()) {
                app.syncState = "Exercise sync is off: grant Health Connect access in Settings"
                return@withLock
            }
            app.syncState = "Syncing exercise…"
            val db = app.userDb
            val now = Instant.now()
            val last = db.setting("hc_last_sync")?.toLongOrNull()?.let { Instant.ofEpochMilli(it) }
            var token = db.setting("hc_token")
            var changes = 0
            var seen = 0

            suspend fun readSince(since: Instant) {
                notes += "reading sessions since ${local(since)}"
                var page: String? = null
                do {
                    val r = client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class,
                        timeRangeFilter = TimeRangeFilter.after(since), pageToken = page))
                    for (s in r.records) { seen++; if (upsert(client, s, notes)) changes++ }
                    page = r.pageToken
                } while (page != null)
            }

            if (hours != null) {
                notes.add(0, "forced sync of the last $hours h")
                readSince(now.minus(Duration.ofHours(hours.toLong())))
                notes += "$seen sessions, $changes changed in the diary"
            } else if (token == null) {
                notes += "no changes token: first sync, or the token was dropped"
                // Take the token before reading so nothing written in between is missed.
                token = client.getChangesToken(ChangesTokenRequest(setOf(ExerciseSessionRecord::class)))
                readSince(last ?: now.minus(Duration.ofDays(1)))
            } else {
                while (true) {
                    // A token restored from a backup belongs to another install; treat any failure like expiry.
                    val r = try { client.getChanges(token!!) } catch (e: Exception) { notes += "changes token refused: $e"; null }
                    if (r == null || r.changesTokenExpired) {
                        if (r != null) notes += "changes token expired"
                        token = client.getChangesToken(ChangesTokenRequest(setOf(ExerciseSessionRecord::class)))
                        readSince(last ?: now.minus(Duration.ofDays(1)))
                        break
                    }
                    for (c in r.changes) when (c) {
                        is UpsertionChange -> (c.record as? ExerciseSessionRecord)?.let { if (upsert(client, it, notes)) changes++ }
                        // Removed at the source: the diary entry stays.
                        is DeletionChange -> notes += "deleted in Health Connect: ${c.recordId}; " + (db.exerciseByHcId(c.recordId)
                            ?.let { "its entry \"${it.name}\" on ${it.date} is kept" + if (it.deleted) " (deleted here earlier)" else "" }
                            ?: "no entry here has that id")
                    }
                    token = r.nextChangesToken
                    if (!r.hasMore) break
                }
            }
            // A forced sync leaves the point that ordinary syncs continue from alone.
            if (hours == null) {
                db.setSetting("hc_token", token)
                db.setSetting("hc_last_sync", now.toEpochMilli().toString())
            }
            if (changes > 0) app.changed()
            app.syncState = "Exercise synced at " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) +
                (if (hours != null) " (last $hours h: $seen sessions, $changes changed)" else if (changes > 0) " ($changes changed)" else "")
        } catch (e: kotlinx.coroutines.CancellationException) {
            notes += "sync cancelled"
            throw e
        } catch (e: Exception) {
            app.syncState = "Exercise sync failed: ${e.message ?: e.javaClass.simpleName}"
            notes += "sync failed: $e" + (e.stackTrace.firstOrNull { it.className.startsWith("org.fischman") }?.let { " at $it" } ?: "")
        } finally {
            if (notes.isNotEmpty()) app.syncLog.add(notes)
        }
    }

    /** Facts about sync for the Debug sync screen, as label and value. */
    suspend fun status(): List<Pair<String, String>> {
        val db = app.userDb
        val out = mutableListOf<Pair<String, String>>()
        out += "Health Connect" to when (HealthConnectClient.getSdkStatus(app)) {
            HealthConnectClient.SDK_AVAILABLE -> "available"
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "needs an update"
            else -> "not available"
        }
        if (available()) {
            val granted = try { HealthConnectClient.getOrCreate(app).permissionController.getGrantedPermissions() } catch (e: Exception) { null }
            for (p in permissions) out += "Permission " + p.substringAfterLast('.') to (if (granted == null) "could not be read" else if (p in granted) "granted" else "not granted")
        }
        out += "Last result" to app.syncState.ifEmpty { "no sync yet since the app started" }
        out += "Last successful sync" to (db.setting("hc_last_sync")?.toLongOrNull()?.let { local(Instant.ofEpochMilli(it)) } ?: "never")
        out += "Changes token" to if (db.setting("hc_token") == null) "none" else "held"
        val synced = db.syncedExercises()
        out += "Synced entries" to "${synced.count { !it.deleted }} in the diary (${synced.count { it.edited && !it.deleted }} edited here, " +
            "${synced.count { it.offered != null }} with a choice waiting), ${synced.count { it.deleted }} deleted here"
        return out
    }

    private fun local(t: Instant) = t.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    /**
     * Burned calories the session's own app recorded over the session's time span: its active-calorie records, or
     * failing those its total-calorie records. Records are read and summed here rather than aggregated by Health
     * Connect, whose aggregation only counts apps in its priority list and otherwise invents a resting-burn total.
     */
    private suspend fun calories(client: HealthConnectClient, s: ExerciseSessionRecord, notes: MutableList<String>): Double {
        val range = TimeRangeFilter.between(s.startTime, s.endTime)
        val origin = setOf(s.metadata.dataOrigin)
        // The part of a record's energy that falls inside the session.
        fun inSession(kcal: Double, start: Instant, end: Instant): Double {
            val whole = Duration.between(start, end).toMillis()
            val overlap = Duration.between(maxOf(start, s.startTime), minOf(end, s.endTime)).toMillis()
            return if (whole <= 0 || overlap <= 0) 0.0 else kcal * overlap / whole
        }
        // A failed read fails the sync, which then starts again from the same point next time: recording 0 kcal
        // instead would stick, since nothing about the session changes afterwards.
        val activeRecords = client.readRecords(ReadRecordsRequest(ActiveCaloriesBurnedRecord::class, range, origin)).records
        val active = activeRecords.sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
        notes += "    ${activeRecords.size} active-calorie records: ${fmt(active)} kcal" + spans(activeRecords.map { it.startTime to it.endTime })
        if (active > 0) return active
        val totalRecords = client.readRecords(ReadRecordsRequest(TotalCaloriesBurnedRecord::class, range, origin)).records
        val total = totalRecords.sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
        notes += "    ${totalRecords.size} total-calorie records: ${fmt(total)} kcal" + spans(totalRecords.map { it.startTime to it.endTime })
        return total
    }

    /** For the sync log: how much time records cover, and the first few of them. */
    private fun spans(records: List<Pair<Instant, Instant>>): String {
        if (records.isEmpty()) return ""
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
        return ", covering ${fmt(records.sumOf { Duration.between(it.first, it.second).seconds } / 60.0)} min: " +
            records.take(6).joinToString { time.format(it.first) + "–" + time.format(it.second) } + if (records.size > 6) ", …" else ""
    }

    /**
     * For the sync log: the distance, speed and step records the session's app wrote over its time span, where
     * the permission to read them is granted. Sync does not need them.
     */
    private suspend fun movement(client: HealthConnectClient, s: ExerciseSessionRecord, notes: MutableList<String>) {
        val granted = client.permissionController.getGrantedPermissions()
        val range = TimeRangeFilter.between(s.startTime, s.endTime)
        val origin = setOf(s.metadata.dataOrigin)
        for (kind in MOVEMENT) {
            val name = kind.simpleName!!.removeSuffix("Record").lowercase()
            if (HealthPermission.getReadPermission(kind) !in granted) { notes += "    $name records: no permission"; continue }
            try {
                val r = client.readRecords(ReadRecordsRequest(kind, range, origin))
                val more = if (r.pageToken != null) " (first page)" else ""
                notes += "    ${r.records.size} $name records$more" + when (kind) {
                    DistanceRecord::class -> r.records.map { it as DistanceRecord }.let { d ->
                        ": ${fmt(d.sumOf { it.distance.inMeters })} m" + spans(d.map { it.startTime to it.endTime }) }
                    StepsRecord::class -> r.records.map { it as StepsRecord }.let { d ->
                        ": ${d.sumOf { it.count }} steps" + spans(d.map { it.startTime to it.endTime }) }
                    else -> r.records.map { it as SpeedRecord }.let { d ->
                        val samples = d.flatMap { it.samples }.sortedBy { it.time }
                        val gaps = samples.zipWithNext { a, b -> Duration.between(a.time, b.time).toMillis() / 1000.0 }
                        ": ${samples.size} samples, ${samples.count { it.speed.inMetersPerSecond == 0.0 }} at 0 m/s" +
                            (if (gaps.isEmpty()) "" else "; between samples: median ${fmt(gaps.sorted()[gaps.size / 2])} s, longest ${fmt(gaps.max())} s, " +
                                "${gaps.count { it > 30 }} over 30 s totalling ${fmt(gaps.filter { it > 30 }.sum() / 60)} min") +
                            spans(d.map { it.startTime to it.endTime })
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notes += "    $name records: could not be read: $e"
            }
        }
    }

    /** Stores a session. Returns whether the diary changed. */
    private suspend fun upsert(client: HealthConnectClient, s: ExerciseSessionRecord, notes: MutableList<String>): Boolean {
        val db = app.userDb
        val zone = s.startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(s.startTime)
        val type = typeName(s.exerciseType)
        notes += "session \"${s.title ?: ""}\" ($type) ${local(s.startTime)} to ${local(s.endTime)} from ${s.metadata.dataOrigin.packageName}, id ${s.metadata.id}"
        // Logged to find out what a session carries besides its start and end (e.g. pauses).
        notes += "    ${s.segments.size} segments" + s.segments.groupBy { it.segmentType }.map { (t, of) ->
            "; type $t ×${of.size}" + spans(of.map { it.startTime to it.endTime }) }.joinToString("")
        notes += "    ${s.laps.size} laps" + spans(s.laps.map { it.startTime to it.endTime })
        movement(client, s, notes)
        val fresh = Exercise(
            date = s.startTime.atOffset(zone).toLocalDate(),
            category = if (s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING ||
                s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING) WEIGHTS else CARDIO,
            name = s.title?.takeIf { it.isNotBlank() } ?: type,
            minutes = Duration.between(s.startTime, s.endTime).seconds / 60.0,
            kcal = calories(client, s, notes),
            source = s.metadata.dataOrigin.packageName,
            type = type,
            hcId = s.metadata.id,
            startMs = s.startTime.toEpochMilli(),
            endMs = s.endTime.toEpochMilli(),
        )
        val old = db.exerciseByHcId(s.metadata.id)
        fun result(what: String, changed: Boolean): Boolean { notes += "    -> $what"; return changed }
        return when {
            old == null -> { db.saveExercise(fresh); result("added to ${fresh.date}", true) }
            old.deleted -> result("skipped: its entry was deleted here", false)
            old.edited -> {
                // The user changed this entry; keep theirs and let them choose (shown on the entry).
                val pending = listOf(fresh.name, fresh.minutes, fresh.kcal).joinToString("\u0001")
                if (fresh.name == old.name && fresh.minutes == old.minutes && fresh.kcal == old.kcal) result("same as the entry edited here", false)
                else if (pending == old.pending) result("differs from the entry edited here; the choice is already waiting", false)
                else if (DECLINED + pending == old.pending) result("differs from the entry edited here; \"Keep mine\" was chosen for these values", false)
                else { db.saveExercise(old.copy(pending = pending)); result("differs from the entry edited here; choice offered on the entry", true) }
            }
            else -> {
                val updated = fresh.copy(id = old.id, dupOk = old.dupOk)
                if (updated == old) result("unchanged", false)
                else { db.saveExercise(updated); result("entry updated (was ${fmt(old.minutes)} min, ${fmt(old.kcal)} kcal)", true) }
            }
        }
    }

    private companion object {
        /** Record kinds read only for the sync log. */
        val MOVEMENT = listOf(DistanceRecord::class, SpeedRecord::class, StepsRecord::class)
    }

    private fun typeName(t: Int) = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Running"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill running"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walking"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hiking"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Biking"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Stationary biking"
        ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL -> "Volleyball"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "Pool swimming"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Open-water swimming"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Weightlifting"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength training"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING -> "Rowing"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "Rowing machine"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT -> "Workout"
        else -> "Exercise type $t"
    }
}
