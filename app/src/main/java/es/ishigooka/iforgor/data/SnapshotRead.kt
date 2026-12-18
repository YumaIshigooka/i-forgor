package es.ishigooka.iforgor.data

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import es.ishigooka.iforgor.domain.DoseStatus
import java.time.Clock
import java.time.LocalDate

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
