package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The one SQLite row mounter: Cursor-to-domain reads and domain-to-ContentValues
 * writes. Incremental writes and backup replacement both go through it, so a
 * schema column is added in one place. [BackupCodec] stays separate because the
 * JSON shape is a versioned external contract.
 */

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
        archivedPillName = getStringOrNull("archived_pill_name"),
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

// ------------------------------------------------------------ model -> values

internal fun pillValues(
    pill: Pill,
    createdAt: Long? = null,
    includeId: Boolean = false,
): ContentValues =
    ContentValues().apply {
        if (includeId) put("id", pill.id)
        put("name", pill.name)
        put("strength", pill.strength)
        put("notes", pill.notes)
        put("color_argb", pill.colorArgb)
        put("stock_count", pill.stockCount)
        put("units_per_dose", pill.unitsPerDose)
        put("sound_path", pill.soundPath)
        put("ring_style", pill.ringStyle.name)
        put("active", if (pill.active) 1 else 0)
        if (createdAt != null) put("created_at", createdAt)
    }

internal fun ruleValues(
    rule: AlarmRule,
    pillId: Long = rule.pillId,
    includeId: Boolean = false,
): ContentValues =
    ContentValues().apply {
        if (includeId) put("id", rule.id)
        put("pill_id", pillId)
        put("default_minutes", toMinutes(rule.defaultTime))
        put("enabled", if (rule.enabled) 1 else 0)
        put("start_date", rule.startDate?.toString())
        put("end_date", rule.endDate?.toString())
    }

internal fun overrideValues(
    ruleId: Long,
    day: DayOfWeek,
    time: LocalTime,
): ContentValues =
    ContentValues().apply {
        put("rule_id", ruleId)
        put("day_of_week", day.value)
        put("minutes", toMinutes(time))
    }

internal fun doseValues(
    dose: Dose,
    includeId: Boolean = false,
): ContentValues =
    ContentValues().apply {
        if (includeId) put("id", dose.id)
        put("rule_id", dose.ruleId)
        put("pill_id", dose.pillId)
        put("archived_pill_name", dose.archivedPillName)
        put("local_date", dose.localDate.toString())
        put("scheduled_at", dose.scheduledAt.toEpochMilli())
        put("status", dose.status.name)
        put("acted_at", dose.actedAt?.toEpochMilli())
        put("snoozed_until", dose.snoozedUntil?.toEpochMilli())
        put("auto_snooze_count", dose.autoSnoozeCount)
        put("snooze_count", dose.snoozeCount)
    }

internal fun toMinutes(time: LocalTime): Int = time.hour * 60 + time.minute
