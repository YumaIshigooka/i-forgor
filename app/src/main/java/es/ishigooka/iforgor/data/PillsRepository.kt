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
)

/** One rule occurrence to materialize in a batch. */
data class EnsureDoseRequest(
    val rule: AlarmRule,
    val scheduledAt: Instant,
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
    }

    // ---------------------------------------------------------------- pills

    /**
     * Inserts or updates a pill and replaces its rules.
     *
     * [rules] is the complete set for this pill: removed rules and rules whose
     * schedule changed lose their `PENDING` doses (O1/O2). Terminal history is
     * never touched. Returns the pill id.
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
                    val duplicateIds =
                        rules
                            .map { it.id }
                            .filter { it != 0L }
                            .groupingBy { it }
                            .eachCount()
                            .filterValues { it > 1 }
                            .keys
                    require(duplicateIds.isEmpty()) {
                        "duplicate rule ids: $duplicateIds"
                    }

                    for (rule in rules) {
                        require(rule.pillId == 0L || rule.pillId == id) {
                            "rule ${rule.id} is labelled for pill ${rule.pillId}, not $id"
                        }
                        if (rule.id != 0L) {
                            val owner = ruleOwner(db, rule.id)
                            if (owner == null) {
                                throw NoSuchElementException("alarm rule ${rule.id} not found")
                            }
                            require(owner == id) {
                                "rule ${rule.id} is owned by pill $owner, not $id"
                            }
                        }
                    }

                    val existing = readRulesForPill(db, id)
                    val incomingIds = rules.map { it.id }.filter { it != 0L }.toSet()

                    for (old in existing) {
                        if (old.id !in incomingIds) {
                            deletePendingDoses(db, "rule_id = ?", arrayOf(old.id.toString()))
                            db.delete("alarm_rules", "id = ?", arrayOf(old.id.toString()))
                        }
                    }

                    for (rule in rules) {
                        val old = existing.firstOrNull { it.id == rule.id }
                        if (old != null && scheduleChanged(old, rule)) {
                            deletePendingDoses(db, "rule_id = ?", arrayOf(rule.id.toString()))
                        }
                        val ruleId = upsertRule(db, rule, id)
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
     * of once per dose. The boot pipeline should use this form.
     */
    suspend fun ensureDoses(
        requests: List<EnsureDoseRequest>,
        zone: ZoneId,
    ): List<Dose?> =
        locked {
            if (requests.isEmpty()) return@locked emptyList()
            val db = helper.writableDatabase
            val doses =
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
            reloadLocked()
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
            var corrupt = 0
            val overrides = readOverrides(db)
            val pills =
                db
                    .rawQuery("SELECT * FROM pills ORDER BY created_at, id", null)
                    .use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                runCatching { add(cursor.toPill()) }
                                    .onFailure { corrupt++ }
                            }
                        }
                    }
            val rules =
                db.rawQuery("SELECT * FROM alarm_rules ORDER BY id", null).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            runCatching {
                                val id = cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                                add(cursor.toAlarmRule(overrides[id].orEmpty()))
                            }.onFailure { corrupt++ }
                        }
                    }
                }
            val doses =
                db
                    .rawQuery("SELECT * FROM doses ORDER BY scheduled_at DESC", null)
                    .use { cursor -> cursor.readDoses { corrupt++ } }
            Snapshot(pills = pills, rules = rules, doses = doses, corruptRows = corrupt)
        }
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

    private fun readOverrides(db: SQLiteDatabase): Map<Long, Map<DayOfWeek, LocalTime>> =
        db
            .rawQuery("SELECT rule_id, day_of_week, minutes FROM day_overrides", null)
            .use { cursor -> cursor.readOverrides() }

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

    private fun Cursor.readOverrides(): Map<Long, Map<DayOfWeek, LocalTime>> {
        val result = mutableMapOf<Long, MutableMap<DayOfWeek, LocalTime>>()
        while (moveToNext()) {
            runCatching {
                val ruleId = getLong(0)
                val day = DayOfWeek.of(getInt(1))
                result.getOrPut(ruleId) { mutableMapOf() }[day] = fromMinutes(getInt(2))
            }
        }
        return result
    }

    private fun queryDose(
        db: SQLiteDatabase,
        doseId: Long,
    ): Dose? =
        db
            .rawQuery("SELECT * FROM doses WHERE id = ?", arrayOf(doseId.toString()))
            .use { cursor -> if (cursor.moveToFirst()) cursor.toDose() else null }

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
                put("ring_style", pill.ringStyle?.name)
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
                },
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

    private fun Cursor.readDoses(onCorrupt: () -> Unit = {}): List<Dose> =
        buildList {
            while (moveToNext()) {
                runCatching { add(toDose()) }.onFailure { onCorrupt() }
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
}
