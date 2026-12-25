package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.core.database.sqlite.transaction
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The published view of the database.
 *
 * [doses] is a window, not the full table: every `PENDING` dose plus terminal
 * doses inside the repository's retention window. Old terminal rows are not
 * represented; mutations that must reach them (aged missed actions) resolve by
 * id at the write seam.
 */
data class Snapshot(
    val pills: List<Pill> = emptyList(),
    val rules: List<AlarmRule> = emptyList(),
    val doses: List<Dose> = emptyList(),
    val corruptRows: Int = 0,
    val corruptRuleIds: Set<Long> = emptySet(),
    val corruptPillIds: Set<Long> = emptySet(),
    val corruptUnattributed: Boolean = false,
) {
    /**
     * Rules whose pending doses must not be cleaned while corruption exists.
     *
     * A corrupt row can hide the rule that would explain a stale dose, so the
     * runtime pauses cleanup only for implicated rules. Returns null when the
     * corrupt row's owner cannot be read; callers then fall back to skipping
     * all stale cleanup (fail safe).
     */
    fun suspectRuleIds(): Set<Long>? {
        if (corruptUnattributed) return null
        if (corruptRows == 0) return emptySet()
        return buildSet {
            addAll(corruptRuleIds)
            if (corruptPillIds.isNotEmpty()) {
                rules
                    .filter { it.pillId in corruptPillIds }
                    .forEach { add(it.id) }
            }
        }
    }
}

/** One rule occurrence to materialize in a batch. */
data class EnsureDoseRequest(
    val rule: AlarmRule,
    val scheduledAt: Instant,
)

/** A `PENDING` dose whose occurrence moved in the current zone. */
data class RescheduleRequest(
    val doseId: Long,
    val scheduledAt: Instant,
)

/**
 * The row changes from one [es.ishigooka.iforgor.domain.AlarmPolicy] pass.
 *
 * [missedAt] is the single action time for every missed transition in the
 * batch, so the plan is deterministic and cheap to apply.
 */
data class DosePlan(
    val staleDoseIds: Collection<Long> = emptyList(),
    val rescheduled: List<RescheduleRequest> = emptyList(),
    val missedDoseIds: Collection<Long> = emptyList(),
    val missedAt: Instant,
)

/** The plan rows that actually changed; runtime effects follow this outcome. */
data class DosePlanOutcome(
    val deletedDoseIds: Set<Long> = emptySet(),
    val rescheduledDoseIds: Set<Long> = emptySet(),
    val missedDoseIds: Set<Long> = emptySet(),
)

/**
 * Single source of truth for the UI and the alarm pipeline.
 *
 * All database access is serialized by [mutex], and the snapshot is refreshed
 * after every write while that lock is held, so readers never see a torn
 * snapshot or an older one published after a newer one.
 * [generation] advances with every successful write while that same lock is
 * held, giving derived reads an invalidation signal that does not depend on a
 * structurally different snapshot.
 *
 * The source owns the display read state. [refreshDisplay] runs one joinable
 * read in [readScope] for every reader; [refresh] remains the separate barrier
 * read for the alarm pipeline. Any failed read is recorded in [readState] and
 * keeps the last published snapshot.
 *
 * Multi-step writes use explicit transactions. Single-row writes use
 * conditional SQL so a stale caller cannot rewrite terminal history.
 */
class PillsRepository(
    private val helper: Db,
    private val time: AppTime = AppTime.Default,
    private val retentionDays: Int = DOSE_RETENTION_DAYS,
    private val readScope: CoroutineScope,
) : SnapshotSource,
    CalendarSource,
    BackupStore {
    private val mutex = Mutex()

    private val _snapshot = MutableStateFlow(Snapshot())
    override val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    private val _readState = MutableStateFlow(SnapshotReadState.Loading)
    override val readState: StateFlow<SnapshotReadState> = _readState.asStateFlow()

    private val _generation = MutableStateFlow(0L)
    override val generation: StateFlow<Long> = _generation.asStateFlow()

    override fun current(): Snapshot = _snapshot.value

    private val userActionFrom: Set<DoseStatus> =
        setOf(DoseStatus.PENDING, DoseStatus.MISSED)

    private val missedFrom: Set<DoseStatus> = setOf(DoseStatus.PENDING)

    override suspend fun refresh() = locked { reloadLocked(publish = false) }

    private val displayReadLock = Any()
    private var displayRead: Job? = null

    override fun refreshDisplay(): Job =
        synchronized(displayReadLock) {
            val current = displayRead
            if (current != null && current.isActive) {
                current
            } else {
                readScope
                    .launch {
                        if (_readState.value != SnapshotReadState.Loaded) {
                            _readState.value = SnapshotReadState.Loading
                        }
                        try {
                            locked { reloadLocked(publish = false) }
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (_: Throwable) {
                            // reloadLocked recorded the failure for every reader.
                        }
                    }.also { displayRead = it }
            }
        }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private fun reloadLocked(publish: Boolean = true) {
        try {
            _snapshot.value = readSnapshot(helper.writableDatabase, time, retentionDays)
            _readState.value = SnapshotReadState.Loaded
            if (publish) _generation.update { it + 1 }
        } catch (error: Throwable) {
            _readState.value = SnapshotReadState.Failed
            throw error
        }
    }

    // ---------------------------------------------------------------- pills

    /**
     * Inserts or updates a pill and replaces its complete rule set.
     *
     * Removed rules and rules whose schedule changed lose their `PENDING`
     * doses (O1/O2); terminal history is never touched. Prefer [applyPillEdit]
     * from UI code — this method trusts the caller for every pill column and
     * for the complete rule set. A new rule with no explicit start is bounded
     * at its first upcoming occurrence by the write seam.
     */
    suspend fun savePill(
        pill: Pill,
        rules: List<AlarmRule>,
    ): Long =
        locked {
            val db = helper.writableDatabase
            val pillId =
                db.transaction {
                    val id = upsertPill(db, pill)
                    val existing = readRulesForPill(db, id).associateBy { it.id }
                    val incomingIds = rules.map { it.id }.filter { it != 0L }.toSet()
                    writeRules(
                        db = db,
                        pillId = id,
                        rules = rules,
                        removedRuleIds = existing.keys - incomingIds,
                        existing = existing,
                    )
                    id
                }
            reloadLocked()
            pillId
        }

    /**
     * Applies only what the user changed, merging the rest inside the write
     * transaction.
     *
     * The stored pill supplies the fields the edit does not name (colour and
     * stock); presentation comes from [PillEdit.preferences] explicitly. Stored
     * rules that are neither edited nor in
     * [PillEdit.removedRuleIds] stay untouched — including rows the snapshot
     * skipped as corrupt — so an edit can never delete evidence the P28
     * fail-safe is protecting. Only an explicit removal deletes a rule and its
     * `PENDING` doses (O1/O2). Returns the pill id.
     */
    suspend fun applyPillEdit(edit: PillEdit): Long =
        locked {
            val db = helper.writableDatabase
            val pillId =
                db.transaction {
                    val stored =
                        edit.pillId.takeIf { it != 0L }?.let { id ->
                            readPill(db, id) ?: throw NoSuchElementException("pill $id not found")
                        }
                    val pill =
                        Pill(
                            id = edit.pillId,
                            name = edit.name.trim(),
                            strength = edit.strength?.trim()?.ifEmpty { null },
                            notes = edit.notes?.trim()?.ifEmpty { null },
                            colorArgb = stored?.colorArgb ?: Pill.DEFAULT_COLOR,
                            stockCount = stored?.stockCount,
                            unitsPerDose = edit.unitsPerDose,
                            soundPath = edit.preferences.soundPath,
                            ringStyle = edit.preferences.ringStyle,
                            active = edit.active,
                        )
                    val id = upsertPill(db, pill)
                    writeRules(
                        db = db,
                        pillId = id,
                        rules = edit.rules,
                        removedRuleIds = edit.removedRuleIds,
                        existing = readRulesForPillLenient(db, id),
                    )
                    id
                }
            reloadLocked()
            pillId
        }

    /**
     * Deletes a pill and its rules.
     *
     * By default only `PENDING` doses go; terminal history stays and is stamped
     * with the pill's current name so it remains readable (P8). With
     * [deleteHistory], every dose for the pill is removed instead.
     */
    suspend fun deletePill(
        pillId: Long,
        deleteHistory: Boolean = false,
    ) = locked {
        val db = helper.writableDatabase
        db.transaction {
            if (deleteHistory) {
                db.delete("doses", "pill_id = ?", arrayOf(pillId.toString()))
            } else {
                val name =
                    readPillName(db, pillId)?.takeIf {
                        it.isNotBlank() && it.length <= Pill.MAX_NAME_LENGTH
                    }
                if (name != null) {
                    val values = ContentValues().apply { put("archived_pill_name", name) }
                    db.update(
                        "doses",
                        values,
                        "pill_id = ? AND status != ?",
                        arrayOf(pillId.toString(), DoseStatus.PENDING.name),
                    )
                }
                deletePendingDoses(db, "pill_id = ?", arrayOf(pillId.toString()))
            }
            db.delete("pills", "id = ?", arrayOf(pillId.toString()))
        }
        reloadLocked()
    }

    // ---------------------------------------------------------------- doses

    /**
     * Returns the dose for this rule/date, creating a `PENDING` row if absent.
     *
     * Returns null if the rule no longer exists, so a caller racing a rule
     * deletion cannot create an orphan dose. The unique `(rule_id, local_date)`
     * index makes the insert idempotent.
     */
    suspend fun ensureDose(
        rule: AlarmRule,
        scheduledAt: Instant,
        zone: ZoneId,
    ): Dose? = ensureDoses(listOf(EnsureDoseRequest(rule, scheduledAt)), zone).single()

    /**
     * Materializes several occurrences and refreshes the snapshot once instead
     * of once per dose. The boot pipeline should use this form. The batch is
     * all-or-nothing: a failed insert rolls back every row in the request.
     */
    suspend fun ensureDoses(
        requests: List<EnsureDoseRequest>,
        zone: ZoneId,
    ): List<Dose?> =
        locked {
            if (requests.isEmpty()) return@locked emptyList()
            val db = helper.writableDatabase
            var changed = false
            val doses =
                db.transaction {
                    requests.map { request ->
                        val rule = request.rule
                        val date = request.scheduledAt.atZone(zone).toLocalDate()
                        if (!ruleExists(db, rule.id)) {
                            null
                        } else {
                            val existing = queryDose(db, rule.id, date)
                            if (existing != null) {
                                existing
                            } else {
                                changed = true
                                insertDose(db, rule, request.scheduledAt, date)
                            }
                        }
                    }
                }
            reloadLocked(publish = changed)
            doses
        }

    /**
     * Marks a dose taken. Allowed from `PENDING` or `MISSED` (taken late).
     * Returns false when the dose is unknown or already terminal.
     */
    suspend fun markTaken(
        doseId: Long,
        at: Instant = time.now(),
    ): Boolean = setStatus(doseId, DoseStatus.TAKEN, at, userActionFrom)

    /**
     * Marks a dose skipped. Allowed from `PENDING` or `MISSED` (skipped late).
     * Returns false when the dose is unknown or already terminal.
     */
    suspend fun markSkipped(
        doseId: Long,
        at: Instant = time.now(),
    ): Boolean = setStatus(doseId, DoseStatus.SKIPPED, at, userActionFrom)

    /**
     * Marks a pending dose missed. Returns false when it is already terminal.
     */
    suspend fun markMissed(
        doseId: Long,
        at: Instant = time.now(),
    ): Boolean = setStatus(doseId, DoseStatus.MISSED, at, missedFrom)

    private suspend fun setStatus(
        doseId: Long,
        status: DoseStatus,
        at: Instant,
        from: Set<DoseStatus>,
    ): Boolean =
        locked {
            val db = helper.writableDatabase
            val placeholders = from.joinToString(", ") { "?" }
            val sql =
                "UPDATE doses SET status = ?, acted_at = ?, snoozed_until = NULL " +
                    "WHERE id = ? AND status IN ($placeholders)"
            val updated =
                db.compileStatement(sql).use { statement ->
                    statement.bindString(1, status.name)
                    statement.bindLong(2, at.toEpochMilli())
                    statement.bindLong(3, doseId)
                    from.forEachIndexed { index, allowed ->
                        statement.bindString(4 + index, allowed.name)
                    }
                    statement.executeUpdateDelete()
                }
            if (updated > 0) reloadLocked()
            updated > 0
        }

    /**
     * Snoozes a `PENDING` dose.
     *
     * [auto] is true for timeout-driven snoozes. [expectedAutoSnoozeCount] is
     * the count the caller observed; the update is a compare-and-set so two
     * timeout handlers cannot both increment the ladder (G2). A manual snooze
     * resets `autoSnoozeCount` to zero.
     *
     * @throws IllegalArgumentException if [until] is not after [now], or if an
     * auto snooze omits [expectedAutoSnoozeCount].
     * @return false when the dose is unknown, no longer `PENDING`, or the
     * observed count has changed.
     */
    suspend fun snooze(
        doseId: Long,
        until: Instant,
        auto: Boolean,
        expectedAutoSnoozeCount: Int? = null,
        now: Instant = time.now(),
    ): Boolean =
        locked {
            require(until.isAfter(now)) { "snooze target must be in the future" }
            val casCount =
                if (auto) {
                    requireNotNull(expectedAutoSnoozeCount) {
                        "auto snooze requires the observed autoSnoozeCount"
                    }.toLong()
                } else {
                    null
                }
            val db = helper.writableDatabase
            val cas = if (auto) " AND auto_snooze_count = ?" else ""
            val sql =
                """
                UPDATE doses SET
                    status = ?,
                    snoozed_until = ?,
                    auto_snooze_count = CASE WHEN ? = 1
                        THEN auto_snooze_count + 1 ELSE 0 END,
                    snooze_count = snooze_count + 1,
                    acted_at = NULL
                WHERE id = ? AND status = ?$cas
                """.trimIndent()
            val updated =
                db.compileStatement(sql).use { statement ->
                    statement.bindString(1, DoseStatus.PENDING.name)
                    statement.bindLong(2, until.toEpochMilli())
                    statement.bindLong(3, if (auto) 1L else 0L)
                    statement.bindLong(4, doseId)
                    statement.bindString(5, DoseStatus.PENDING.name)
                    casCount?.let { statement.bindLong(6, it) }
                    statement.executeUpdateDelete()
                }
            if (updated > 0) reloadLocked()
            updated > 0
        }

    /**
     * Updates a `PENDING` dose's `scheduled_at`, preserving status, snooze and
     * counts. Used for a timezone move; false if the row is gone or terminal.
     */
    suspend fun rescheduleDose(
        doseId: Long,
        scheduledAt: Instant,
    ): Boolean =
        locked {
            val db = helper.writableDatabase
            val updated =
                db
                    .compileStatement(
                        "UPDATE doses SET scheduled_at = ? WHERE id = ? AND status = ?",
                    ).use { statement ->
                        statement.bindLong(1, scheduledAt.toEpochMilli())
                        statement.bindLong(2, doseId)
                        statement.bindString(3, DoseStatus.PENDING.name)
                        statement.executeUpdateDelete()
                    }
            if (updated > 0) reloadLocked()
            updated > 0
        }

    /** Deletes a single pending dose (stale plan row); terminal history is untouched. */
    suspend fun deletePendingDose(doseId: Long): Boolean =
        locked {
            val db = helper.writableDatabase
            val deleted =
                db.delete(
                    "doses",
                    "id = ? AND status = ?",
                    arrayOf(doseId.toString(), DoseStatus.PENDING.name),
                )
            if (deleted > 0) reloadLocked()
            deleted > 0
        }

    /**
     * Applies one policy pass in a single transaction: deletes stale `PENDING`
     * rows, reschedules moved `PENDING` rows, then marks `PENDING` rows missed.
     * Every statement keeps the same status guard as its single-row method, so
     * a stale caller cannot rewrite terminal history. The snapshot is
     * published once after commit; a failed transaction leaves no partial
     * writes and publishes nothing.
     */
    suspend fun applyDosePlan(plan: DosePlan): DosePlanOutcome =
        locked {
            val db = helper.writableDatabase
            val deleted = mutableSetOf<Long>()
            val rescheduled = mutableSetOf<Long>()
            val missed = mutableSetOf<Long>()
            db.transaction {
                db.compileStatement("DELETE FROM doses WHERE id = ? AND status = ?").use { statement ->
                    plan.staleDoseIds.forEach { doseId ->
                        statement.clearBindings()
                        statement.bindLong(1, doseId)
                        statement.bindString(2, DoseStatus.PENDING.name)
                        if (statement.executeUpdateDelete() > 0) deleted += doseId
                    }
                }
                db.compileStatement("UPDATE doses SET scheduled_at = ? WHERE id = ? AND status = ?").use { statement ->
                    plan.rescheduled.forEach { request ->
                        statement.clearBindings()
                        statement.bindLong(1, request.scheduledAt.toEpochMilli())
                        statement.bindLong(2, request.doseId)
                        statement.bindString(3, DoseStatus.PENDING.name)
                        if (statement.executeUpdateDelete() > 0) rescheduled += request.doseId
                    }
                }
                db
                    .compileStatement(
                        "UPDATE doses SET status = ?, acted_at = ?, snoozed_until = NULL " +
                            "WHERE id = ? AND status = ?",
                    ).use { statement ->
                        plan.missedDoseIds.forEach { doseId ->
                            statement.clearBindings()
                            statement.bindString(1, DoseStatus.MISSED.name)
                            statement.bindLong(2, plan.missedAt.toEpochMilli())
                            statement.bindLong(3, doseId)
                            statement.bindString(4, DoseStatus.PENDING.name)
                            if (statement.executeUpdateDelete() > 0) missed += doseId
                        }
                    }
            }
            if (deleted.isNotEmpty() || rescheduled.isNotEmpty() || missed.isNotEmpty()) reloadLocked()
            DosePlanOutcome(
                deletedDoseIds = deleted,
                rescheduledDoseIds = rescheduled,
                missedDoseIds = missed,
            )
        }

    /** Clears a pending dose's snooze time; false if it is no longer pending. */
    suspend fun clearSnooze(doseId: Long): Boolean =
        locked {
            val db = helper.writableDatabase
            val updated =
                db
                    .compileStatement(
                        "UPDATE doses SET snoozed_until = NULL WHERE id = ? AND status = ?",
                    ).use { statement ->
                        statement.bindLong(1, doseId)
                        statement.bindString(2, DoseStatus.PENDING.name)
                        statement.executeUpdateDelete()
                    }
            if (updated > 0) reloadLocked()
            updated > 0
        }

    /** Pending doses in scheduled order. */
    suspend fun pendingDoses(): List<Dose> =
        locked {
            helper.readableDatabase
                .rawQuery(
                    "SELECT * FROM doses WHERE status = ? ORDER BY scheduled_at",
                    arrayOf(DoseStatus.PENDING.name),
                ).use { cursor -> cursor.readDoses() }
        }

    /**
     * The complete day-index input for [[from], [to]], inclusive.
     *
     * Doses, pills and rules are read under the mutation lock and in one read
     * transaction, so callers never combine rows from different generations.
     */
    override suspend fun dayRange(
        from: LocalDate,
        to: LocalDate,
    ): DayRange =
        locked {
            readDayRange(helper.readableDatabase, from, to)
        }

    // ---------------------------------------------------------- backup/restore

    /**
     * Reads the whole database, not the snapshot window.
     *
     * The row-level mapping and the restorable-envelope filter live in
     * [BackupRows]; this method owns the repository lock, the read transaction
     * and publication of the matching snapshot.
     */
    override suspend fun readBackup(): BackupRead =
        locked {
            val db = helper.readableDatabase
            db.transaction(exclusive = false) { BackupRows.read(db) }
        }

    /**
     * Replaces every pill, rule, override and dose in one transaction.
     *
     * The row writers live in [BackupRows] and [DbMapping]. A failure at any
     * point rolls the whole replacement back, so the pre-import rows and the
     * published snapshot stay intact.
     */
    override suspend fun replaceBackup(database: BackupDatabase) =
        locked {
            val db = helper.writableDatabase
            db.transaction { BackupRows.replace(db, database) }
            reloadLocked()
        }

    // --------------------------------------------------------------- reads

    private fun ruleOwner(
        db: SQLiteDatabase,
        ruleId: Long,
    ): Long? =
        db
            .rawQuery(
                "SELECT pill_id FROM alarm_rules WHERE id = ?",
                arrayOf(ruleId.toString()),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

    private fun ruleExists(
        db: SQLiteDatabase,
        ruleId: Long,
    ): Boolean =
        db
            .rawQuery(
                "SELECT 1 FROM alarm_rules WHERE id = ?",
                arrayOf(ruleId.toString()),
            ).use { cursor -> cursor.moveToFirst() }

    private fun insertDose(
        db: SQLiteDatabase,
        rule: AlarmRule,
        scheduledAt: Instant,
        date: LocalDate,
    ): Dose {
        val pending =
            Dose(
                ruleId = rule.id,
                pillId = rule.pillId,
                localDate = date,
                scheduledAt = scheduledAt,
            )
        val id =
            db.insertWithOnConflict(
                "doses",
                null,
                doseValues(pending),
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        if (id != -1L) {
            return pending.copy(id = id)
        }
        return queryDose(db, rule.id, date)
            ?: throw SQLiteException("Failed to insert dose for rule ${rule.id} on $date")
    }

    private fun readRulesForPill(
        db: SQLiteDatabase,
        pillId: Long,
    ): List<AlarmRule> {
        val overrides = readOverridesForPill(db, pillId)
        return db
            .rawQuery(
                "SELECT * FROM alarm_rules WHERE pill_id = ? ORDER BY id",
                arrayOf(pillId.toString()),
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                        add(cursor.toAlarmRule(overrides[id].orEmpty()))
                    }
                }
            }
    }

    private fun queryDose(
        db: SQLiteDatabase,
        ruleId: Long,
        date: LocalDate,
    ): Dose? =
        db
            .rawQuery(
                "SELECT * FROM doses WHERE rule_id = ? AND local_date = ?",
                arrayOf(ruleId.toString(), date.toString()),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.toDose() else null }

    // -------------------------------------------------------------- writes

    private fun upsertPill(
        db: SQLiteDatabase,
        pill: Pill,
    ): Long {
        require(pill.name.length <= Pill.MAX_NAME_LENGTH) {
            "pill name must be at most ${Pill.MAX_NAME_LENGTH} characters"
        }
        val values =
            pillValues(
                pill = pill,
                createdAt = if (pill.id == 0L) time.now().toEpochMilli() else null,
            )
        return if (pill.id == 0L) {
            db.insertOrThrow("pills", null, values)
        } else {
            val updated = db.update("pills", values, "id = ?", arrayOf(pill.id.toString()))
            check(updated == 1) { "pill ${pill.id} not found" }
            pill.id
        }
    }

    private fun upsertRule(
        db: SQLiteDatabase,
        rule: AlarmRule,
        pillId: Long,
    ): Long {
        val values = ruleValues(rule, pillId = pillId)
        return if (rule.id == 0L) {
            db.insertOrThrow("alarm_rules", null, values)
        } else {
            val updated = db.update("alarm_rules", values, "id = ?", arrayOf(rule.id.toString()))
            check(updated == 1) { "alarm rule ${rule.id} not found" }
            rule.id
        }
    }

    private fun deletePendingDoses(
        db: SQLiteDatabase,
        where: String,
        args: Array<String>,
    ) {
        db.delete("doses", "status = ? AND $where", arrayOf(DoseStatus.PENDING.name) + args)
    }

    private fun scheduleChanged(
        old: AlarmRule,
        new: AlarmRule,
    ): Boolean =
        old.defaultTime != new.defaultTime ||
            old.overrides != new.overrides ||
            old.startDate != new.startDate ||
            old.endDate != new.endDate ||
            old.enabled != new.enabled

    /**
     * Writes the edited rules, deletes only [removedRuleIds], and drops the
     * `PENDING` doses of a rule whose schedule changed.
     *
     * A new rule with no explicit course start is bounded at its first
     * upcoming occurrence here, at the rule-writing seam, so every write path
     * gets the R7 guard. Rules that already have an id keep a null start for
     * legacy compatibility.
     *
     * [existing] is the lenient view of the stored rules: a corrupt row is
     * absent there and therefore never deleted by omission.
     */
    private fun writeRules(
        db: SQLiteDatabase,
        pillId: Long,
        rules: List<AlarmRule>,
        removedRuleIds: Set<Long>,
        existing: Map<Long, AlarmRule>,
    ) {
        val now = time.now()
        val zone = time.zone()
        val boundRules =
            rules.map { rule ->
                if (rule.id == 0L && rule.startDate == null) {
                    val start = Schedule.firstUpcomingDate(rule, now, zone)
                    if (start != null) rule.copy(startDate = start) else rule
                } else {
                    rule
                }
            }
        val editedIds = boundRules.map { it.id }.toSet()
        val duplicateIds =
            boundRules
                .map { it.id }
                .filter { it != 0L }
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicateIds.isEmpty()) { "duplicate rule ids: $duplicateIds" }
        require(removedRuleIds.intersect(editedIds).isEmpty()) {
            "a rule cannot be edited and removed at once: ${removedRuleIds.intersect(editedIds)}"
        }

        for (rule in boundRules) {
            require(rule.pillId == 0L || rule.pillId == pillId) {
                "rule ${rule.id} is labelled for pill ${rule.pillId}, not $pillId"
            }
            if (rule.id != 0L) {
                val owner =
                    ruleOwner(db, rule.id)
                        ?: throw NoSuchElementException("alarm rule ${rule.id} not found")
                require(owner == pillId) {
                    "rule ${rule.id} is owned by pill $owner, not $pillId"
                }
            }
        }

        for (ruleId in removedRuleIds) {
            val owner =
                ruleOwner(db, ruleId)
                    ?: throw NoSuchElementException("alarm rule $ruleId not found")
            require(owner == pillId) {
                "rule $ruleId is owned by pill $owner, not $pillId"
            }
            deletePendingDoses(db, "rule_id = ?", arrayOf(ruleId.toString()))
            db.delete("alarm_rules", "id = ?", arrayOf(ruleId.toString()))
        }

        for (rule in boundRules) {
            val old = existing[rule.id]
            if (old != null && scheduleChanged(old, rule)) {
                deletePendingDoses(db, "rule_id = ?", arrayOf(rule.id.toString()))
            }
            val ruleId = upsertRule(db, rule, pillId)
            db.delete("day_overrides", "rule_id = ?", arrayOf(ruleId.toString()))
            for ((day, time) in rule.overrides) {
                db.insertOrThrow(
                    "day_overrides",
                    null,
                    overrideValues(ruleId, day, time),
                )
            }
        }
    }

    private fun readPill(
        db: SQLiteDatabase,
        pillId: Long,
    ): Pill? =
        db
            .rawQuery("SELECT * FROM pills WHERE id = ?", arrayOf(pillId.toString()))
            .use { cursor -> if (cursor.moveToFirst()) cursor.toPill() else null }

    private fun readPillName(
        db: SQLiteDatabase,
        pillId: Long,
    ): String? =
        db
            .rawQuery("SELECT name FROM pills WHERE id = ?", arrayOf(pillId.toString()))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    /** [readRulesForPill] for edits: unreadable rows are skipped, not fatal (P28). */
    private fun readRulesForPillLenient(
        db: SQLiteDatabase,
        pillId: Long,
    ): Map<Long, AlarmRule> {
        val overrides = readOverridesForPill(db, pillId)
        return db
            .rawQuery(
                "SELECT * FROM alarm_rules WHERE pill_id = ? ORDER BY id",
                arrayOf(pillId.toString()),
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val id =
                            runCatching { cursor.getLong(cursor.getColumnIndexOrThrow("id")) }
                                .getOrNull() ?: continue
                        runCatching { cursor.toAlarmRule(overrides[id].orEmpty()) }
                            .getOrNull()
                            ?.let { put(id, it) }
                    }
                }
            }
    }

    // ------------------------------------------------------------- mapping

    /**
     * One dose by id, including rows outside the snapshot window.
     *
     * Aged-out `MISSED` doses are no longer in the snapshot, but a notification
     * action must still be able to take or skip them (P13, R6). Returns null for
     * a missing or unreadable row.
     */
    suspend fun dose(doseId: Long): Dose? =
        locked {
            helper.readableDatabase
                .rawQuery("SELECT * FROM doses WHERE id = ?", arrayOf(doseId.toString()))
                .use { cursor ->
                    if (!cursor.moveToFirst()) {
                        null
                    } else {
                        runCatching { cursor.toDose() }.getOrNull()
                    }
                }
        }

    companion object {
        /** Terminal-dose history kept in the snapshot: today plus this many past days. */
        const val DOSE_RETENTION_DAYS: Int = 30
    }
}
