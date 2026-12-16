package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.core.database.sqlite.transaction
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
 *
 * Multi-step writes use explicit transactions. Single-row writes use
 * conditional SQL so a stale caller cannot rewrite terminal history.
 */
class PillsRepository(
    private val helper: Db,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val retentionDays: Int = DOSE_RETENTION_DAYS,
) {
    private val mutex = Mutex()

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    fun current(): Snapshot = _snapshot.value

    private val userActionFrom: Set<DoseStatus> =
        setOf(DoseStatus.PENDING, DoseStatus.MISSED)

    private val missedFrom: Set<DoseStatus> = setOf(DoseStatus.PENDING)

    suspend fun refresh() = locked { reloadLocked() }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private fun reloadLocked() {
        _snapshot.value = readAll()
        rowsLoaded = true
    }

    /**
     * Refreshes only the dose window, keeping the pill/rule baseline.
     *
     * Dose-only writes are the hot path; re-reading the small pill/rule tables
     * on every taken/snoozed/missed transition would be wasted work, and
     * re-reading all history is exactly what the retention window avoids.
     */
    private fun reloadDosesLocked() {
        if (!rowsLoaded) {
            reloadLocked()
            return
        }
        val db = helper.writableDatabase
        val section = db.transaction(exclusive = false) { readDoseSection(db) }
        doseCorruption = section.corruption
        val base = _snapshot.value
        val pills = pillRuleCorruption
        _snapshot.value =
            base.copy(
                doses = section.doses,
                corruptRows = pills.rows + doseCorruption.rows,
                corruptRuleIds = pills.ruleIds + doseCorruption.ruleIds,
                corruptPillIds = pills.pillIds,
                corruptUnattributed = pills.unattributed || doseCorruption.unattributed,
            )
    }

    /** Corruption counters of the currently published snapshot, split by source. */
    private data class Corruption(
        var rows: Int = 0,
        val ruleIds: MutableSet<Long> = mutableSetOf(),
        val pillIds: MutableSet<Long> = mutableSetOf(),
        var unattributed: Boolean = false,
    )

    private data class PillRuleSection(
        val pills: List<Pill>,
        val rules: List<AlarmRule>,
        val corruption: Corruption,
    )

    private data class DoseSection(
        val doses: List<Dose>,
        val corruption: Corruption,
    )

    private var pillRuleCorruption = Corruption()
    private var doseCorruption = Corruption()

    /** False until a full (windowed) read has established the pill/rule baseline. */
    private var rowsLoaded = false

    // ---------------------------------------------------------------- pills

    /**
     * Inserts or updates a pill and replaces its complete rule set.
     *
     * Removed rules and rules whose schedule changed lose their `PENDING`
     * doses (O1/O2); terminal history is never touched. Prefer [applyPillEdit]
     * from UI code — this method trusts the caller for every pill column and
     * for the complete rule set.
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

    /** Deletes a pill and its rules; `PENDING` doses go, terminal history stays. */
    suspend fun deletePill(pillId: Long) =
        locked {
            val db = helper.writableDatabase
            db.transaction {
                deletePendingDoses(db, "pill_id = ?", arrayOf(pillId.toString()))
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
            val doses =
                db.transaction {
                    requests.map { request ->
                        val rule = request.rule
                        val date = request.scheduledAt.atZone(zone).toLocalDate()
                        if (!ruleExists(db, rule.id)) {
                            null
                        } else {
                            queryDose(db, rule.id, date)
                                ?: insertDose(db, rule, request.scheduledAt, date)
                        }
                    }
                }
            reloadDosesLocked()
            doses
        }

    /**
     * Marks a dose taken. Allowed from `PENDING` or `MISSED` (taken late).
     * Returns false when the dose is unknown or already terminal.
     */
    suspend fun markTaken(
        doseId: Long,
        at: Instant = Instant.now(),
    ): Boolean = setStatus(doseId, DoseStatus.TAKEN, at, userActionFrom)

    /**
     * Marks a dose skipped. Allowed from `PENDING` or `MISSED` (skipped late).
     * Returns false when the dose is unknown or already terminal.
     */
    suspend fun markSkipped(
        doseId: Long,
        at: Instant = Instant.now(),
    ): Boolean = setStatus(doseId, DoseStatus.SKIPPED, at, userActionFrom)

    /**
     * Marks a pending dose missed. Returns false when it is already terminal.
     */
    suspend fun markMissed(
        doseId: Long,
        at: Instant = Instant.now(),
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
            if (updated > 0) reloadDosesLocked()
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
        now: Instant = Instant.now(),
    ): Boolean =
        locked {
            require(until.isAfter(now)) { "snooze target must be in the future" }
            val observedCount =
                if (auto) {
                    requireNotNull(expectedAutoSnoozeCount) {
                        "auto snooze requires the observed autoSnoozeCount"
                    }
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
                    if (auto) {
                        statement.bindLong(6, observedCount!!.toLong())
                    }
                    statement.executeUpdateDelete()
                }
            if (updated > 0) reloadDosesLocked()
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
            if (updated > 0) reloadDosesLocked()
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
            if (deleted > 0) reloadDosesLocked()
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
            if (deleted.isNotEmpty() || rescheduled.isNotEmpty() || missed.isNotEmpty()) reloadDosesLocked()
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
            if (updated > 0) reloadDosesLocked()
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

    /** Doses with a local date in [[from], [to]], inclusive. */
    suspend fun dosesBetween(
        from: LocalDate,
        to: LocalDate,
    ): List<Dose> =
        locked {
            helper.readableDatabase
                .rawQuery(
                    "SELECT * FROM doses WHERE local_date BETWEEN ? AND ? ORDER BY scheduled_at",
                    arrayOf(from.toString(), to.toString()),
                ).use { cursor -> cursor.readDoses() }
        }

    // --------------------------------------------------------------- reads

    private fun readAll(): Snapshot {
        val db = helper.writableDatabase
        return db.transaction(exclusive = false) {
            val pillRule = readPillRuleSection(db)
            val doseSection = readDoseSection(db)
            pillRuleCorruption = pillRule.corruption
            doseCorruption = doseSection.corruption
            Snapshot(
                pills = pillRule.pills,
                rules = pillRule.rules,
                doses = doseSection.doses,
                corruptRows = pillRuleCorruption.rows + doseCorruption.rows,
                corruptRuleIds = pillRuleCorruption.ruleIds + doseCorruption.ruleIds,
                corruptPillIds = pillRuleCorruption.pillIds,
                corruptUnattributed = pillRuleCorruption.unattributed || doseCorruption.unattributed,
            )
        }
    }

    private fun readPillRuleSection(db: SQLiteDatabase): PillRuleSection {
        val corruption = Corruption()
        val overrides =
            readOverrides(db) { ruleId ->
                corruption.rows++
                if (ruleId == null) corruption.unattributed = true else corruption.ruleIds += ruleId
            }
        val pills =
            db
                .rawQuery("SELECT * FROM pills ORDER BY created_at, id", null)
                .use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            val id =
                                runCatching {
                                    cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                                }.getOrNull()
                            runCatching { cursor.toPill() }
                                .onSuccess { add(it) }
                                .onFailure {
                                    corruption.rows++
                                    if (id == null) corruption.unattributed = true else corruption.pillIds += id
                                }
                        }
                    }
                }
        val rules =
            db.rawQuery("SELECT * FROM alarm_rules ORDER BY id", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id =
                            runCatching {
                                cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                            }.getOrNull()
                        runCatching {
                            add(
                                cursor.toAlarmRule(
                                    if (id == null) emptyMap() else overrides[id].orEmpty(),
                                ),
                            )
                        }.onFailure {
                            corruption.rows++
                            if (id == null) corruption.unattributed = true else corruption.ruleIds += id
                        }
                    }
                }
            }
        return PillRuleSection(pills = pills, rules = rules, corruption = corruption)
    }

    /**
     * Reads the dose window: every `PENDING` dose (open or snoozed, regardless
     * of age) plus terminal doses whose local date is within [retentionDays].
     * Malformed dates are always read so they can still be counted as corrupt.
     */
    private fun readDoseSection(db: SQLiteDatabase): DoseSection {
        val corruption = Corruption()
        val cutoff = LocalDate.now(clock).minusDays(retentionDays.toLong()).toString()
        val doses =
            db
                .rawQuery(
                    "SELECT * FROM doses WHERE status = ? OR local_date >= ? OR local_date NOT GLOB ? " +
                        "ORDER BY scheduled_at DESC",
                    arrayOf(DoseStatus.PENDING.name, cutoff, ISO_DATE_GLOB),
                ).use { cursor ->
                    cursor.readDoses { ruleId ->
                        corruption.rows++
                        if (ruleId == null) corruption.unattributed = true else corruption.ruleIds += ruleId
                    }
                }
        return DoseSection(doses = doses, corruption = corruption)
    }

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
        val values =
            ContentValues().apply {
                put("rule_id", rule.id)
                put("pill_id", rule.pillId)
                put("local_date", date.toString())
                put("scheduled_at", scheduledAt.toEpochMilli())
                put("status", DoseStatus.PENDING.name)
                put("auto_snooze_count", 0)
                put("snooze_count", 0)
            }
        val id =
            db.insertWithOnConflict(
                "doses",
                null,
                values,
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        if (id != -1L) {
            return Dose(
                id = id,
                ruleId = rule.id,
                pillId = rule.pillId,
                localDate = date,
                scheduledAt = scheduledAt,
            )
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

    private fun readOverrides(
        db: SQLiteDatabase,
        onCorrupt: (Long?) -> Unit = {},
    ): Map<Long, Map<DayOfWeek, LocalTime>> =
        db
            .rawQuery("SELECT rule_id, day_of_week, minutes FROM day_overrides", null)
            .use { cursor -> cursor.readOverrides(onCorrupt) }

    private fun readOverridesForPill(
        db: SQLiteDatabase,
        pillId: Long,
    ): Map<Long, Map<DayOfWeek, LocalTime>> =
        db
            .rawQuery(
                """
                SELECT o.rule_id, o.day_of_week, o.minutes
                FROM day_overrides o
                JOIN alarm_rules r ON r.id = o.rule_id
                WHERE r.pill_id = ?
                """.trimIndent(),
                arrayOf(pillId.toString()),
            ).use { cursor -> cursor.readOverrides() }

    private fun Cursor.readOverrides(onCorrupt: (Long?) -> Unit = {}): Map<Long, Map<DayOfWeek, LocalTime>> {
        val result = mutableMapOf<Long, MutableMap<DayOfWeek, LocalTime>>()
        while (moveToNext()) {
            val ruleId = runCatching { getLong(0) }.getOrNull()
            if (ruleId == null) {
                onCorrupt(null)
                continue
            }
            runCatching {
                val day = DayOfWeek.of(getInt(1))
                result.getOrPut(ruleId) { mutableMapOf() }[day] = fromMinutes(getInt(2))
            }.onFailure { onCorrupt(ruleId) }
        }
        return result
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
        val values =
            ContentValues().apply {
                put("name", pill.name)
                put("strength", pill.strength)
                put("notes", pill.notes)
                put("color_argb", pill.colorArgb)
                put("stock_count", pill.stockCount)
                put("units_per_dose", pill.unitsPerDose)
                put("sound_path", pill.soundPath)
                put("ring_style", pill.ringStyle.name)
                put("active", if (pill.active) 1 else 0)
                if (pill.id == 0L) put("created_at", System.currentTimeMillis())
            }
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
        val values =
            ContentValues().apply {
                put("pill_id", pillId)
                put("default_minutes", toMinutes(rule.defaultTime))
                put("enabled", if (rule.enabled) 1 else 0)
                put("start_date", rule.startDate?.toString())
                put("end_date", rule.endDate?.toString())
            }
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
        val editedIds = rules.map { it.id }.toSet()
        val duplicateIds =
            rules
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

        for (rule in rules) {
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

        for (rule in rules) {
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
                    ContentValues().apply {
                        put("rule_id", ruleId)
                        put("day_of_week", day.value)
                        put("minutes", toMinutes(time))
                    },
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

    private fun Cursor.toPill(): Pill =
        Pill(
            id = getLong(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")),
            strength = getStringOrNull("strength"),
            notes = getStringOrNull("notes"),
            colorArgb = getInt(getColumnIndexOrThrow("color_argb")),
            stockCount = getIntOrNull("stock_count"),
            unitsPerDose = getInt(getColumnIndexOrThrow("units_per_dose")),
            soundPath = getStringOrNull("sound_path"),
            ringStyle =
                getStringOrNull("ring_style")?.let { raw ->
                    RingStyle.entries.firstOrNull { it.name == raw }
                        ?: error("Unknown ring style: $raw")
                } ?: RingStyle.NOTIFICATION,
            active = getInt(getColumnIndexOrThrow("active")) != 0,
        )

    private fun Cursor.toAlarmRule(overrides: Map<DayOfWeek, LocalTime>): AlarmRule =
        AlarmRule(
            id = getLong(getColumnIndexOrThrow("id")),
            pillId = getLong(getColumnIndexOrThrow("pill_id")),
            defaultTime = fromMinutes(getInt(getColumnIndexOrThrow("default_minutes"))),
            overrides = overrides,
            enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
            startDate = getStringOrNull("start_date")?.let(LocalDate::parse),
            endDate = getStringOrNull("end_date")?.let(LocalDate::parse),
        )

    private fun Cursor.toDose(): Dose =
        Dose(
            id = getLong(getColumnIndexOrThrow("id")),
            ruleId = getLong(getColumnIndexOrThrow("rule_id")),
            pillId = getLong(getColumnIndexOrThrow("pill_id")),
            localDate = LocalDate.parse(getString(getColumnIndexOrThrow("local_date"))),
            scheduledAt = Instant.ofEpochMilli(getLong(getColumnIndexOrThrow("scheduled_at"))),
            status =
                getString(getColumnIndexOrThrow("status")).let { raw ->
                    DoseStatus.entries.firstOrNull { it.name == raw }
                        ?: error("Unknown dose status: $raw")
                },
            actedAt = getLongOrNull("acted_at")?.let(Instant::ofEpochMilli),
            snoozedUntil = getLongOrNull("snoozed_until")?.let(Instant::ofEpochMilli),
            autoSnoozeCount = getInt(getColumnIndexOrThrow("auto_snooze_count")),
            snoozeCount = getInt(getColumnIndexOrThrow("snooze_count")),
        )

    private fun Cursor.readDoses(onCorrupt: (Long?) -> Unit = {}): List<Dose> =
        buildList {
            while (moveToNext()) {
                val ruleId = runCatching { getLong(getColumnIndexOrThrow("rule_id")) }.getOrNull()
                runCatching { add(toDose()) }.onFailure { onCorrupt(ruleId) }
            }
        }

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.getIntOrNull(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }

    private fun Cursor.getLongOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun toMinutes(time: LocalTime): Int = time.hour * 60 + time.minute

    private fun fromMinutes(minutes: Int): LocalTime = LocalTime.of(minutes / 60, minutes % 60)

    companion object {
        /** Terminal-dose history kept in the snapshot: today plus this many past days. */
        const val DOSE_RETENTION_DAYS: Int = 30

        private const val ISO_DATE_GLOB = "[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]"
    }
}
