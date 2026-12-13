package org.fischman.nomlog

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/**
 * Copies exercise sessions from Health Connect into the diary. After the first sync (which reads one day back)
 * it asks Health Connect for everything changed since the previous sync, using a changes token; if the token has
 * expired it reads sessions since the previous sync's time instead.
 *
 * An entry, once in the diary, stays until the user deletes it: a session deleted in Health Connect keeps its entry.
 *
 * With a calorie rate for steps set (see [STEPS_RATE]), each sync also makes or updates one entry per day for the steps
 * taken outside exercise sessions (see [syncSteps]).
 *
 * Every sync that saw a session, a deletion, a change to a steps entry or an error is written to [App.syncLog].
 */
class HealthSync(private val app: App) {
    val exercisePermission = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    val stepsPermission = HealthPermission.getReadPermission(StepsRecord::class)
    val weightPermission = HealthPermission.getReadPermission(WeightRecord::class)
    val permissions = setOf(
        exercisePermission,
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        stepsPermission,
        weightPermission,
    )
    private val mutex = Mutex()

    fun available() = HealthConnectClient.getSdkStatus(app) == HealthConnectClient.SDK_AVAILABLE

    /**
     * The latest weight in Health Connect, in kg, for a Compendium activity's calories (X22); null without Health
     * Connect, without access to weight, or with no weight there. Read when needed, never stored.
     */
    suspend fun latestWeightKg(): Double? = try {
        if (!available()) {
            null
        } else {
            val client = HealthConnectClient.getOrCreate(app)
            if (weightPermission !in client.permissionController.getGrantedPermissions()) {
                null
            } else {
                client.readRecords(
                    ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.before(Instant.now()), ascendingOrder = false, pageSize = 1),
                ).records.firstOrNull()?.weight?.inKilograms
            }
        }
    } catch (e: Exception) {
        null
    }

    /** Syncs. With [hours], reads every session of the last so many hours again instead of only what changed. */
    suspend fun sync(hours: Int? = null) = mutex.withLock {
        // A backup file from a newer NomLog: no changes at all, not even to the sync's token (see Backup.tooNew).
        if (app.tooNew != null) return@withLock
        val notes = mutableListOf<String>()
        try {
            if (!available()) {
                app.syncState = "Health Connect is not available on this device"
                return@withLock
            }
            val client = HealthConnectClient.getOrCreate(app)
            val granted = client.permissionController.getGrantedPermissions()
            if (exercisePermission !in granted) {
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
                    val r = client.readRecords(
                        ReadRecordsRequest(
                            ExerciseSessionRecord::class,
                            timeRangeFilter = TimeRangeFilter.after(since),
                            pageToken = page,
                        ),
                    )
                    for (s in r.records) {
                        seen++
                        if (upsert(client, s, notes)) changes++
                    }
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
                    val r = try {
                        client.getChanges(token!!)
                    } catch (e: Exception) {
                        notes += "changes token refused: $e"
                        null
                    }
                    if (r == null || r.changesTokenExpired) {
                        if (r != null) notes += "changes token expired"
                        token = client.getChangesToken(ChangesTokenRequest(setOf(ExerciseSessionRecord::class)))
                        readSince(last ?: now.minus(Duration.ofDays(1)))
                        break
                    }
                    for (c in r.changes) {
                        when (c) {
                            is UpsertionChange -> (c.record as? ExerciseSessionRecord)?.let { if (upsert(client, it, notes)) changes++ }
                            // Removed at the source: the diary entry stays.
                            is DeletionChange -> notes += "deleted in Health Connect: ${c.recordId}; " + (
                                db.exerciseByHcId(c.recordId)
                                    ?.let {
                                        "its entry \"${it.name}\" on ${it.date} is kept" +
                                            if (it.deleted) " (deleted here earlier)" else ""
                                    }
                                    ?: "no entry here has that id"
                                )
                        }
                    }
                    token = r.nextChangesToken
                    if (!r.hasMore) break
                }
            }
            if (stepsPermission in granted) {
                val from = if (hours != null) now.minus(Duration.ofHours(hours.toLong())) else last ?: now.minus(Duration.ofDays(1))
                changes += syncSteps(client, from.atZone(ZoneId.systemDefault()).toLocalDate(), now, hours != null, notes)
            }
            // A forced sync leaves the point that ordinary syncs continue from alone.
            if (hours == null) {
                db.setSetting("hc_token", token)
                db.setSetting("hc_last_sync", now.toEpochMilli().toString())
            }
            if (changes > 0) app.changed()
            app.syncState = "Exercise synced at " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) +
                (
                    if (hours != null) {
                        " (last $hours h: $seen sessions, $changes changed)"
                    } else if (changes > 0) {
                        " ($changes changed)"
                    } else {
                        ""
                    }
                    )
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
            val granted = try {
                HealthConnectClient.getOrCreate(app).permissionController.getGrantedPermissions()
            } catch (
                e: Exception,
            ) {
                null
            }
            for (p in permissions) {
                out +=
                    "Permission " + p.substringAfterLast('.') to
                    (
                        if (granted == null) {
                            "could not be read"
                        } else if (p in granted) {
                            "granted"
                        } else {
                            "not granted"
                        }
                        )
            }
        }
        out += "Last result" to app.syncState.ifEmpty { "no sync yet since the app started" }
        out += "Last successful sync" to (db.setting("hc_last_sync")?.toLongOrNull()?.let { local(Instant.ofEpochMilli(it)) } ?: "never")
        out += "Changes token" to if (db.setting("hc_token") == null) "none" else "held"
        out += "Steps" to (
            db.setting(STEPS_RATE)?.let { "$it kcal per 1000 steps, the first ${db.setting(STEPS_FREE) ?: "0"} of a day not counted" }
                ?: "not counted (no calorie rate set)"
            )
        val synced = db.syncedExercises()
        out +=
            "Synced entries" to "${synced.count { !it.deleted }} in the diary (${synced.count { it.edited && !it.deleted }} edited here, " +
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
        fun inSession(kcal: Double, start: Instant, end: Instant) = share(kcal, start, end, s.startTime, s.endTime)
        // A failed read fails the sync, which then starts again from the same point next time: recording 0 kcal
        // instead would stick, since nothing about the session changes afterwards.
        val activeRecords = client.readRecords(ReadRecordsRequest(ActiveCaloriesBurnedRecord::class, range, origin)).records
        val active = activeRecords.sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
        notes +=
            "    ${activeRecords.size} active-calorie records: ${fmt(active)} kcal" +
            spans(activeRecords.map { it.startTime to it.endTime })
        if (active > 0) return active
        val totalRecords = client.readRecords(ReadRecordsRequest(TotalCaloriesBurnedRecord::class, range, origin)).records
        val total = totalRecords.sumOf { inSession(it.energy.inKilocalories, it.startTime, it.endTime) }
        notes +=
            "    ${totalRecords.size} total-calorie records: ${fmt(total)} kcal" + spans(totalRecords.map { it.startTime to it.endTime })
        return total
    }

    /** The part of [amount], spread evenly over [start]..[end], that falls inside [from]..[to]. */
    private fun share(amount: Double, start: Instant, end: Instant, from: Instant, to: Instant): Double {
        val whole = Duration.between(start, end).toMillis()
        val overlap = Duration.between(maxOf(start, from), minOf(end, to)).toMillis()
        return if (whole <= 0 || overlap <= 0) 0.0 else amount * overlap / whole
    }

    /** For the sync log: how much time records cover, and the first few of them. */
    private fun spans(records: List<Pair<Instant, Instant>>): String {
        if (records.isEmpty()) return ""
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
        return ", covering ${fmt(records.sumOf { Duration.between(it.first, it.second).seconds } / 60.0)} min: " +
            records.take(6).joinToString { time.format(it.first) + "–" + time.format(it.second) } + if (records.size > 6) ", …" else ""
    }

    /** Stores a session. Returns whether the diary changed. */
    private suspend fun upsert(client: HealthConnectClient, s: ExerciseSessionRecord, notes: MutableList<String>): Boolean {
        val zone = s.startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(s.startTime)
        val type = typeName(s.exerciseType)
        notes +=
            "session \"${s.title ?: ""}\" ($type) ${local(
                s.startTime,
            )} to ${local(s.endTime)} from ${s.metadata.dataOrigin.packageName}, id ${s.metadata.id}"
        // Logged to find out what a session carries besides its start and end (e.g. pauses).
        notes += "    ${s.segments.size} segments" + s.segments.groupBy { it.segmentType }.map { (t, of) ->
            "; type $t ×${of.size}" + spans(of.map { it.startTime to it.endTime })
        }.joinToString("")
        notes += "    ${s.laps.size} laps" + spans(s.laps.map { it.startTime to it.endTime })
        val fresh = Exercise(
            date = s.startTime.atOffset(zone).toLocalDate(),
            category = if (s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING ||
                s.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
            ) {
                WEIGHTS
            } else {
                CARDIO
            },
            name = s.title?.takeIf { it.isNotBlank() } ?: type,
            minutes = Duration.between(s.startTime, s.endTime).seconds / 60.0,
            kcal = calories(client, s, notes),
            source = s.metadata.dataOrigin.packageName,
            type = type,
            hcId = s.metadata.id,
            startMs = s.startTime.toEpochMilli(),
            endMs = s.endTime.toEpochMilli(),
        )
        return store(fresh, notes)
    }

    /**
     * Saves [fresh], as read from Health Connect, over the entry with its [Exercise.hcId], unless the user deleted
     * that entry or edited it: then a differing [fresh] is offered on the entry. Returns whether the diary changed.
     */
    private fun store(fresh: Exercise, notes: MutableList<String>): Boolean {
        val db = app.userDb
        val old = db.exerciseByHcId(fresh.hcId!!)
        fun result(what: String, changed: Boolean): Boolean {
            notes += "    -> $what"
            return changed
        }
        return when {
            old == null -> {
                db.saveExercise(fresh)
                result("added to ${fresh.date}", true)
            }
            old.deleted -> result("skipped: its entry was deleted here", false)
            old.edited -> {
                // The user changed this entry; keep theirs and let them choose (shown on the entry).
                val pending = listOf(fresh.name, fresh.minutes, fresh.kcal).joinToString("\u0001")
                if (fresh.name == old.name &&
                    fresh.minutes == old.minutes &&
                    fresh.kcal == old.kcal
                ) {
                    result("same as the entry edited here", false)
                } else if (pending == old.pending) {
                    result("differs from the entry edited here; the choice is already waiting", false)
                } else if (DECLINED + pending == old.pending) {
                    result("differs from the entry edited here; \"Keep mine\" was chosen for these values", false)
                } else {
                    db.saveExercise(old.copy(pending = pending))
                    result("differs from the entry edited here; choice offered on the entry", true)
                }
            }
            else -> {
                val updated = fresh.copy(id = old.id, dupOk = old.dupOk)
                if (updated == old) {
                    result("unchanged", false)
                } else {
                    db.saveExercise(updated)
                    result("entry updated (was ${fmt(old.minutes)} min, ${fmt(old.kcal)} kcal)", true)
                }
            }
        }
    }

    /**
     * Makes or updates the steps entry of each day from [from] to today (at most 31 days): the steps Health Connect
     * counts outside every exercise session of the day, from any app, so that the steps of a run whose calories a
     * session brings are not counted again. Of steps that several apps recorded, Health Connect's total keeps those of
     * the app first in the user's priority list; if that total is 0, the app with the most steps counts. Returns how many entries changed. Writes its notes only
     * when an entry changed or [always].
     */
    private suspend fun syncSteps(
        client: HealthConnectClient,
        from: LocalDate,
        now: Instant,
        always: Boolean,
        notes: MutableList<String>,
    ): Int {
        val db = app.userDb
        val rate = db.setting(STEPS_RATE)?.toDoubleOrNull()?.takeIf { it > 0 } ?: return 0
        val free = db.setting(STEPS_FREE)?.toLongOrNull() ?: 0
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        var changed = 0
        var day = maxOf(from, today.minusDays(30))
        while (day <= today) {
            val start = day.atStartOfDay(zone).toInstant()
            val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant(), now)
            val sessions = mutableListOf<Pair<Instant, Instant>>()
            var page: String? = null
            do {
                val r = client.readRecords(
                    ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.between(start, end), pageToken = page),
                )
                sessions += r.records.map { it.startTime to it.endTime }
                page = r.pageToken
            } while (page != null)
            val outside = gaps(start, end, sessions)
            val aggregated = outside.sumOf { (a, b) ->
                val r = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(a, b)))
                r[StepsRecord.COUNT_TOTAL] ?: 0L
            }
            // Health Connect's total leaves out apps missing from its priority list for steps. If that leaves nothing,
            // the app with the most steps outside sessions counts.
            val byApp = if (aggregated > 0) {
                emptyMap()
            } else {
                val raw = mutableListOf<StepsRecord>()
                page = null
                do {
                    val r = client.readRecords(
                        ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(start, end), pageToken = page),
                    )
                    raw += r.records
                    page = r.pageToken
                } while (page != null)
                raw.groupBy { it.metadata.dataOrigin.packageName }.mapValues { (_, rs) ->
                    rs.sumOf { r -> outside.sumOf { (a, b) -> share(r.count.toDouble(), r.startTime, r.endTime, a, b) } }.roundToLong()
                }
            }
            val steps = if (aggregated > 0) aggregated else byApp.values.maxOrNull() ?: 0L
            val id = "steps:$day"
            val mine = mutableListOf(
                "steps on $day: $steps outside ${sessions.size} sessions" +
                    if (byApp.isEmpty()) {
                        ""
                    } else {
                        " (none in Health Connect's total; by app: " +
                            byApp.entries.joinToString { "${it.key} ${it.value}" } +
                            ")"
                    },
            )
            if (steps == 0L && db.exerciseByHcId(id) == null) {
                if (always) notes += mine
            } else {
                val fresh = Exercise(
                    date = day,
                    name = "Steps",
                    kcal = stepsKcal(steps, rate, free),
                    source = STEPS_SOURCE,
                    type = "Steps",
                    hcId = id,
                    steps = steps,
                )
                val c = store(fresh, mine)
                if (c) changed++
                if (c || always) notes += mine
            }
            day = day.plusDays(1)
        }
        return changed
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

/** Settings: burned calories per 1000 steps (no setting: steps are not counted), and the steps a day does not count. */
const val STEPS_RATE = "steps_kcal_per_1000"
const val STEPS_FREE = "steps_free"
