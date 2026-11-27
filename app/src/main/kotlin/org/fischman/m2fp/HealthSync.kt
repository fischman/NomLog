package org.fischman.m2fp

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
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
 */
class HealthSync(private val app: App) {
    val exercisePermission = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    val permissions = setOf(
        exercisePermission,
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
    )
    private val mutex = Mutex()

    fun available() = HealthConnectClient.getSdkStatus(app) == HealthConnectClient.SDK_AVAILABLE

    suspend fun sync() = mutex.withLock {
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

            suspend fun readSince(since: Instant) {
                var page: String? = null
                do {
                    val r = client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class,
                        timeRangeFilter = TimeRangeFilter.after(since), pageToken = page))
                    for (s in r.records) if (upsert(client, s)) changes++
                    page = r.pageToken
                } while (page != null)
            }

            if (token == null) {
                // Take the token before reading so nothing written in between is missed.
                token = client.getChangesToken(ChangesTokenRequest(setOf(ExerciseSessionRecord::class)))
                readSince(last ?: now.minus(Duration.ofDays(1)))
            } else {
                while (true) {
                    // A token restored from a backup belongs to another install; treat any failure like expiry.
                    val r = try { client.getChanges(token!!) } catch (e: Exception) { null }
                    if (r == null || r.changesTokenExpired) {
                        token = client.getChangesToken(ChangesTokenRequest(setOf(ExerciseSessionRecord::class)))
                        readSince(last ?: now.minus(Duration.ofDays(1)))
                        break
                    }
                    for (c in r.changes) when (c) {
                        is UpsertionChange -> (c.record as? ExerciseSessionRecord)?.let { if (upsert(client, it)) changes++ }
                        is DeletionChange -> db.exerciseByHcId(c.recordId)?.let {
                            // Removed at the source: drop our copy (and any tombstone).
                            db.raw.execSQL("DELETE FROM exercise WHERE id = ?", arrayOf(it.id))
                            changes++
                        }
                    }
                    token = r.nextChangesToken
                    if (!r.hasMore) break
                }
            }
            db.setSetting("hc_token", token)
            db.setSetting("hc_last_sync", now.toEpochMilli().toString())
            if (changes > 0) app.changed()
            app.syncState = "Exercise synced at " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) +
                if (changes > 0) " ($changes changed)" else ""
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.syncState = "Exercise sync failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Burned calories the session's own app recorded over the session's time span: its active-calorie records, or
     * failing those its total-calorie records. Records are read and summed here rather than aggregated by Health
     * Connect, whose aggregation only counts apps in its priority list and otherwise invents a resting-burn total.
     */
    private suspend fun calories(client: HealthConnectClient, s: ExerciseSessionRecord): Double {
        val range = TimeRangeFilter.between(s.startTime, s.endTime)
        val origin = setOf(s.metadata.dataOrigin)
        // The part of a record's energy that falls inside the session.
        fun inSession(kcal: Double, start: Instant, end: Instant): Double {
            val whole = Duration.between(start, end).toMillis()
            val overlap = Duration.between(maxOf(start, s.startTime), minOf(end, s.endTime)).toMillis()
            return if (whole <= 0 || overlap <= 0) 0.0 else kcal * overlap / whole
        }
        val active = client.readRecords(ReadRecordsRequest(ActiveCaloriesBurnedRecord::class, range, origin)).records
            .sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
        // A failed read fails the sync, which then starts again from the same point next time: recording 0 kcal
        // instead would stick, since nothing about the session changes afterwards.
        return if (active > 0) active
        else client.readRecords(ReadRecordsRequest(TotalCaloriesBurnedRecord::class, range, origin)).records
            .sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
    }

    /** Stores a session. Returns whether the diary changed. */
    private suspend fun upsert(client: HealthConnectClient, s: ExerciseSessionRecord): Boolean {
        val db = app.userDb
        val zone = s.startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(s.startTime)
        val type = typeName(s.exerciseType)
        val fresh = Exercise(
            date = s.startTime.atOffset(zone).toLocalDate(),
            category = if (s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING ||
                s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING) WEIGHTS else CARDIO,
            name = s.title?.takeIf { it.isNotBlank() } ?: type,
            minutes = Duration.between(s.startTime, s.endTime).seconds / 60.0,
            kcal = calories(client, s),
            source = s.metadata.dataOrigin.packageName,
            type = type,
            hcId = s.metadata.id,
            startMs = s.startTime.toEpochMilli(),
            endMs = s.endTime.toEpochMilli(),
        )
        val old = db.exerciseByHcId(s.metadata.id)
        when {
            old == null -> db.saveExercise(fresh)
            old.deleted -> return false
            old.edited -> {
                // The user changed this entry; keep theirs and let them choose (shown on the entry).
                val pending = listOf(fresh.name, fresh.minutes, fresh.kcal).joinToString("\u0001")
                if (fresh.name == old.name && fresh.minutes == old.minutes && fresh.kcal == old.kcal || pending == old.pending) return false
                db.saveExercise(old.copy(pending = pending))
            }
            else -> {
                val updated = fresh.copy(id = old.id, dupOk = old.dupOk)
                if (updated == old) return false
                db.saveExercise(updated)
            }
        }
        return true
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
