package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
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
)

/**
 * Single source of truth for the UI and the alarm pipeline.
 *
 * Writes are transactional and refresh [snapshot] afterwards. There is no
 * reactive DB layer; the data is small and explicit refresh is predictable.
 */
class PillsRepository(private val helper: Db) {

    private val _snapshot = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    fun current(): Snapshot = _snapshot.value

    suspend fun refresh() = withContext(Dispatchers.IO) { reload() }

    private fun reload() {
        _snapshot.value = readAll()
    }

    // ---------------------------------------------------------------- pills

    /**
     * Inserts or updates a pill and its rules in one transaction.
     *
     * Removed rules and rules whose schedule changed lose their PENDING doses
     * (O1/O2 in docs/alarm-policy.md). TAKEN/SKIPPED/MISSED history is kept.
     */
    suspend fun savePill(pill: Pill, rules: List<AlarmRule>): Long = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val pillId = db.transaction {
            val id = upsertPill(db, pill)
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
        reload()
        pillId
    }

    suspend fun deletePill(pillId: Long) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.transaction {
            deletePendingDoses(db, "pill_id = ?", arrayOf(pillId.toString()))
            db.delete("pills", "id = ?", arrayOf(pillId.toString()))
        }
        reload()
    }

    // ---------------------------------------------------------------- doses

    /**
     * Returns the dose for this rule/date, creating a PENDING row if absent.
     * The (rule_id, local_date) unique index makes this idempotent.
     */
    suspend fun ensureDose(rule: AlarmRule, scheduledAt: Instant, zone: ZoneId): Dose =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            val date = scheduledAt.atZone(zone).toLocalDate()
            queryDose(db, rule.id, date)?.let { return@withContext it }

            val values = ContentValues().apply {
                put("rule_id", rule.id)
                put("pill_id", rule.pillId)
                put("local_date", date.toString())
                put("scheduled_at", scheduledAt.toEpochMilli())
                put("status", DoseStatus.PENDING.name)
                put("auto_snooze_count", 0)
                put("snooze_count", 0)
            }
            val id = db.insertWithOnConflict(
                "doses",
                null,
                values,
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            val dose = if (id != -1L) {
                Dose(
                    id = id,
                    ruleId = rule.id,
                    pillId = rule.pillId,
                    localDate = date,
                    scheduledAt = scheduledAt,
                )
            } else {
                // A concurrent insert won the race; the row is there now.
                queryDose(db, rule.id, date) ?: error("dose missing after conflict")
            }
            reload()
            dose
        }

    suspend fun markTaken(doseId: Long, at: Instant = Instant.now()) =
        setStatus(doseId, DoseStatus.TAKEN, at)

    suspend fun markSkipped(doseId: Long, at: Instant = Instant.now()) =
        setStatus(doseId, DoseStatus.SKIPPED, at)

    suspend fun markMissed(doseId: Long, at: Instant = Instant.now()) =
        setStatus(doseId, DoseStatus.MISSED, at)

    private suspend fun setStatus(doseId: Long, status: DoseStatus, at: Instant) =
        withContext(Dispatchers.IO) {
            helper.writableDatabase.update(
                "doses",
                ContentValues().apply {
                    put("status", status.name)
                    put("acted_at", at.toEpochMilli())
                    putNull("snoozed_until")
                },
                "id = ?",
                arrayOf(doseId.toString()),
            )
            reload()
        }

    /**
     * Snoozes a dose. [auto] is true for timeout-driven snoozes: those advance
     * [Dose.autoSnoozeCount]. Manual snoozes reset it to zero.
     */
    suspend fun snooze(
        doseId: Long,
        until: Instant,
        auto: Boolean,
        now: Instant = Instant.now(),
    ) = withContext(Dispatchers.IO) {
        require(until.isAfter(now)) { "snooze target must be in the future" }
        val db = helper.writableDatabase
        val dose = queryDose(db, doseId) ?: return@withContext
        db.update(
            "doses",
            ContentValues().apply {
                put("status", DoseStatus.PENDING.name)
                put("snoozed_until", until.toEpochMilli())
                put("auto_snooze_count", if (auto) dose.autoSnoozeCount + 1 else 0)
                put("snooze_count", dose.snoozeCount + 1)
                putNull("acted_at")
            },
            "id = ?",
            arrayOf(doseId.toString()),
        )
        reload()
    }

    suspend fun clearSnooze(doseId: Long) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update(
            "doses",
            ContentValues().apply { putNull("snoozed_until") },
            "id = ?",
            arrayOf(doseId.toString()),
        )
        reload()
    }

    suspend fun pendingDoses(): List<Dose> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "SELECT * FROM doses WHERE status = ? ORDER BY scheduled_at",
            arrayOf(DoseStatus.PENDING.name),
        ).use { c -> c.readDoses() }
    }

    suspend fun dosesBetween(from: LocalDate, to: LocalDate): List<Dose> =
        withContext(Dispatchers.IO) {
            helper.readableDatabase.rawQuery(
                "SELECT * FROM doses WHERE local_date BETWEEN ? AND ? ORDER BY scheduled_at",
                arrayOf(from.toString(), to.toString()),
            ).use { c -> c.readDoses() }
        }

    // --------------------------------------------------------------- reads

    private fun readAll(): Snapshot {
        val db = helper.readableDatabase
        val overrides = readOverrides(db)
        val pills = db.rawQuery("SELECT * FROM pills ORDER BY created_at, id", null)
            .use { c -> buildList { while (c.moveToNext()) add(c.toPill()) } }
        val rules = db.rawQuery("SELECT * FROM alarm_rules ORDER BY id", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getLong(c.getColumnIndexOrThrow("id"))
                    add(c.toAlarmRule(overrides[id].orEmpty()))
                }
            }
        }
        val doses = db.rawQuery("SELECT * FROM doses ORDER BY scheduled_at DESC", null)
            .use { c -> c.readDoses() }
        return Snapshot(pills = pills, rules = rules, doses = doses)
    }

    private fun readRulesForPill(db: SQLiteDatabase, pillId: Long): List<AlarmRule> {
        val overrides = readOverridesForPill(db, pillId)
        return db.rawQuery(
            "SELECT * FROM alarm_rules WHERE pill_id = ? ORDER BY id",
            arrayOf(pillId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getLong(c.getColumnIndexOrThrow("id"))
                    add(c.toAlarmRule(overrides[id].orEmpty()))
                }
            }
        }
    }

    private fun readOverrides(db: SQLiteDatabase): Map<Long, Map<DayOfWeek, LocalTime>> =
        db.rawQuery("SELECT rule_id, day_of_week, minutes FROM day_overrides", null)
            .use { c -> c.readOverrides() }

    private fun readOverridesForPill(
        db: SQLiteDatabase,
        pillId: Long,
    ): Map<Long, Map<DayOfWeek, LocalTime>> =
        db.rawQuery(
            """
            SELECT o.rule_id, o.day_of_week, o.minutes
            FROM day_overrides o
            JOIN alarm_rules r ON r.id = o.rule_id
            WHERE r.pill_id = ?
            """.trimIndent(),
            arrayOf(pillId.toString()),
        ).use { c -> c.readOverrides() }

    private fun Cursor.readOverrides(): Map<Long, Map<DayOfWeek, LocalTime>> {
        val result = mutableMapOf<Long, MutableMap<DayOfWeek, LocalTime>>()
        while (moveToNext()) {
            val ruleId = getLong(0)
            val day = DayOfWeek.of(getInt(1))
            result.getOrPut(ruleId) { mutableMapOf() }[day] = fromMinutes(getInt(2))
        }
        return result
    }

    private fun queryDose(db: SQLiteDatabase, doseId: Long): Dose? =
        db.rawQuery("SELECT * FROM doses WHERE id = ?", arrayOf(doseId.toString()))
            .use { c -> if (c.moveToFirst()) c.toDose() else null }

    private fun queryDose(db: SQLiteDatabase, ruleId: Long, date: LocalDate): Dose? =
        db.rawQuery(
            "SELECT * FROM doses WHERE rule_id = ? AND local_date = ?",
            arrayOf(ruleId.toString(), date.toString()),
        ).use { c -> if (c.moveToFirst()) c.toDose() else null }

    // -------------------------------------------------------------- writes

    private fun upsertPill(db: SQLiteDatabase, pill: Pill): Long {
        val values = ContentValues().apply {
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
            require(updated == 1) { "pill ${pill.id} not found" }
            pill.id
        }
    }

    private fun upsertRule(db: SQLiteDatabase, rule: AlarmRule, pillId: Long): Long {
        val values = ContentValues().apply {
            put("pill_id", pillId)
            put("default_minutes", toMinutes(rule.defaultTime))
            put("enabled", if (rule.enabled) 1 else 0)
            put("start_date", rule.startDate?.toString())
            put("end_date", rule.endDate?.toString())
        }
        return if (rule.id == 0L) {
            db.insertOrThrow("alarm_rules", null, values)
        } else {
            val updated = db.update(
                "alarm_rules",
                values,
                "id = ?",
                arrayOf(rule.id.toString()),
            )
            require(updated == 1) { "alarm rule ${rule.id} not found" }
            rule.id
        }
    }

    private fun deletePendingDoses(db: SQLiteDatabase, where: String, args: Array<String>) {
        db.delete("doses", "status = ? AND $where", arrayOf(DoseStatus.PENDING.name) + args)
    }

    private fun scheduleChanged(old: AlarmRule, new: AlarmRule): Boolean =
        old.defaultTime != new.defaultTime ||
            old.overrides != new.overrides ||
            old.startDate != new.startDate ||
            old.endDate != new.endDate ||
            old.enabled != new.enabled

    // ------------------------------------------------------------- mapping

    private fun Cursor.toPill(): Pill = Pill(
        id = getLong(getColumnIndexOrThrow("id")),
        name = getString(getColumnIndexOrThrow("name")),
        strength = getStringOrNull("strength"),
        notes = getStringOrNull("notes"),
        colorArgb = getInt(getColumnIndexOrThrow("color_argb")),
        stockCount = getIntOrNull("stock_count"),
        unitsPerDose = getInt(getColumnIndexOrThrow("units_per_dose")),
        soundPath = getStringOrNull("sound_path"),
        ringStyle = getStringOrNull("ring_style")?.let(RingStyle::valueOf),
        active = getInt(getColumnIndexOrThrow("active")) != 0,
    )

    private fun Cursor.toAlarmRule(overrides: Map<DayOfWeek, LocalTime>): AlarmRule = AlarmRule(
        id = getLong(getColumnIndexOrThrow("id")),
        pillId = getLong(getColumnIndexOrThrow("pill_id")),
        defaultTime = fromMinutes(getInt(getColumnIndexOrThrow("default_minutes"))),
        overrides = overrides,
        enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
        startDate = getStringOrNull("start_date")?.let(LocalDate::parse),
        endDate = getStringOrNull("end_date")?.let(LocalDate::parse),
    )

    private fun Cursor.toDose(): Dose = Dose(
        id = getLong(getColumnIndexOrThrow("id")),
        ruleId = getLong(getColumnIndexOrThrow("rule_id")),
        pillId = getLong(getColumnIndexOrThrow("pill_id")),
        localDate = LocalDate.parse(getString(getColumnIndexOrThrow("local_date"))),
        scheduledAt = Instant.ofEpochMilli(getLong(getColumnIndexOrThrow("scheduled_at"))),
        status = DoseStatus.valueOf(getString(getColumnIndexOrThrow("status"))),
        actedAt = getLongOrNull("acted_at")?.let(Instant::ofEpochMilli),
        snoozedUntil = getLongOrNull("snoozed_until")?.let(Instant::ofEpochMilli),
        autoSnoozeCount = getInt(getColumnIndexOrThrow("auto_snooze_count")),
        snoozeCount = getInt(getColumnIndexOrThrow("snooze_count")),
    )

    private fun Cursor.readDoses(): List<Dose> =
        buildList { while (moveToNext()) add(toDose()) }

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

    private fun fromMinutes(minutes: Int): LocalTime =
        LocalTime.of(minutes / 60, minutes % 60)
}
