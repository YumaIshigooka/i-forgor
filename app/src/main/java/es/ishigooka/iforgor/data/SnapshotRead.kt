package es.ishigooka.iforgor.data

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.DayRange
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.time.AppTime
import java.time.DayOfWeek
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
 * The repository owns writes and publication; this is the snapshot read seam.
 */
internal fun readSnapshot(
    db: SQLiteDatabase,
    time: AppTime,
    retentionDays: Int,
): Snapshot =
    db.transaction(exclusive = false) {
        val corruption = Corruption()
        val overrides = readOverrides(db) { corruption.rule(it) }
        val pills = readPills(db, corruption)
        val rules = readRules(db, overrides, corruption)
        val cutoff = time.today().minusDays(retentionDays.toLong()).toString()
        val doses =
            db
                .rawQuery(
                    DOSE_WINDOW_SQL,
                    arrayOf(DoseStatus.PENDING.name, cutoff, DoseStatus.PENDING.name),
                ).use { cursor -> cursor.readDoses { corruption.rule(it) } }
        Snapshot(
            pills = pills,
            rules = rules,
            doses = doses,
            corruptRows = corruption.rows,
            corruptRuleIds = corruption.ruleIds,
            corruptPillIds = corruption.pillIds,
            corruptUnattributed = corruption.unattributed,
        )
    }

/**
 * Loads a single coherent day cohort for a date range.
 *
 * The range doses and the pills/rules they refer to come from one read
 * transaction, so a caller never stitches rows from different writes.
 */
internal fun readDayRange(
    db: SQLiteDatabase,
    from: LocalDate,
    to: LocalDate,
): DayRange =
    db.transaction(exclusive = false) {
        val corruption = Corruption()
        val overrides = readOverrides(db) { corruption.rule(it) }
        val pills = readPills(db, corruption)
        val rules = readRules(db, overrides, corruption)
        val doses =
            db
                .rawQuery(
                    "SELECT * FROM doses WHERE local_date BETWEEN ? AND ? ORDER BY scheduled_at",
                    arrayOf(from.toString(), to.toString()),
                ).use { cursor -> cursor.readDoses { corruption.rule(it) } }
        DayRange(doses = doses, pills = pills, rules = rules)
    }

private fun readPills(
    db: SQLiteDatabase,
    corruption: Corruption,
): List<Pill> =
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
                        .onFailure { corruption.pill(id) }
                }
            }
        }

private fun readRules(
    db: SQLiteDatabase,
    overrides: Map<Long, Map<DayOfWeek, LocalTime>>,
    corruption: Corruption,
): List<AlarmRule> =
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
                }.onFailure { corruption.rule(id) }
            }
        }
    }

private class Corruption {
    var rows = 0
    var unattributed = false
    val ruleIds = mutableSetOf<Long>()
    val pillIds = mutableSetOf<Long>()

    fun rule(ruleId: Long?) {
        rows++
        if (ruleId == null) unattributed = true else ruleIds += ruleId
    }

    fun pill(pillId: Long?) {
        rows++
        if (pillId == null) unattributed = true else pillIds += pillId
    }
}
