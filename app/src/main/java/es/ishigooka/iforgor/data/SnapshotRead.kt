package es.ishigooka.iforgor.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The dose window query.
 *
 * Two index-backed branches instead of one OR/NOT-GLOB predicate: the pending
 * branch uses `idx_doses_status_scheduled`, the dated branch uses
 * `idx_doses_local_date`. Both are bounded; the outer sort only touches the
 * windowed rows. The snapshot is therefore not a full view of the table — an
 * old terminal row whose `local_date` is unreadable is outside the window and
 * is neither loaded nor counted.
 */
internal const val DOSE_WINDOW_SQL: String =
    "SELECT * FROM doses INDEXED BY idx_doses_status_scheduled WHERE status = ? " +
        "UNION ALL " +
        "SELECT * FROM doses INDEXED BY idx_doses_local_date " +
        "WHERE local_date >= ? AND status <> ? " +
        "ORDER BY scheduled_at DESC"

/**
 * Loads the published snapshot: pills, rules and the bounded dose window.
 *
 * The repository owns writes and publication; this is the one read seam.
 */
internal fun readSnapshot(
    db: SQLiteDatabase,
    clock: Clock,
    retentionDays: Int,
): Snapshot =
    db.transaction(exclusive = false) {
        var corrupt = 0
        var unattributed = false
        val corruptRuleIds = mutableSetOf<Long>()
        val corruptPillIds = mutableSetOf<Long>()
        val overrides =
            readOverrides(db) { ruleId ->
                corrupt++
                if (ruleId == null) unattributed = true else corruptRuleIds += ruleId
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
                                    corrupt++
                                    if (id == null) unattributed = true else corruptPillIds += id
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
                            corrupt++
                            if (id == null) unattributed = true else corruptRuleIds += id
                        }
                    }
                }
            }
        val cutoff = LocalDate.now(clock).minusDays(retentionDays.toLong()).toString()
        val doses =
            db
                .rawQuery(
                    DOSE_WINDOW_SQL,
                    arrayOf(DoseStatus.PENDING.name, cutoff, DoseStatus.PENDING.name),
                ).use { cursor ->
                    cursor.readDoses { ruleId ->
                        corrupt++
                        if (ruleId == null) unattributed = true else corruptRuleIds += ruleId
                    }
                }
        Snapshot(
            pills = pills,
            rules = rules,
            doses = doses,
            corruptRows = corrupt,
            corruptRuleIds = corruptRuleIds,
            corruptPillIds = corruptPillIds,
            corruptUnattributed = unattributed,
        )
    }

internal fun readOverrides(
    db: SQLiteDatabase,
    onCorrupt: (Long?) -> Unit = {},
): Map<Long, Map<DayOfWeek, LocalTime>> =
    db
        .rawQuery("SELECT rule_id, day_of_week, minutes FROM day_overrides", null)
        .use { cursor -> cursor.readOverrides(onCorrupt) }

internal fun readOverridesForPill(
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

internal fun Cursor.readOverrides(onCorrupt: (Long?) -> Unit = {}): Map<Long, Map<DayOfWeek, LocalTime>> {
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

internal fun Cursor.toPill(): Pill =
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

internal fun Cursor.toAlarmRule(overrides: Map<DayOfWeek, LocalTime>): AlarmRule =
    AlarmRule(
        id = getLong(getColumnIndexOrThrow("id")),
        pillId = getLong(getColumnIndexOrThrow("pill_id")),
        defaultTime = fromMinutes(getInt(getColumnIndexOrThrow("default_minutes"))),
        overrides = overrides,
        enabled = getInt(getColumnIndexOrThrow("enabled")) != 0,
        startDate = getStringOrNull("start_date")?.let(LocalDate::parse),
        endDate = getStringOrNull("end_date")?.let(LocalDate::parse),
    )

internal fun Cursor.toDose(): Dose =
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

internal fun Cursor.readDoses(onCorrupt: (Long?) -> Unit = {}): List<Dose> =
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

private fun fromMinutes(minutes: Int): LocalTime = LocalTime.of(minutes / 60, minutes % 60)
