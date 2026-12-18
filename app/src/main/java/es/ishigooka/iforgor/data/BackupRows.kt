package es.ishigooka.iforgor.data

import android.database.sqlite.SQLiteDatabase
import java.time.Instant

/**
 * The backup SQL, kept apart from [PillsRepository] so the repository still
 * owns the lock, transaction and snapshot publication while row mapping comes
 * from [DbMapping] and the restore envelope comes from [BackupDatabase].
 */
internal object BackupRows {
    /**
     * Reads every table and returns the restorable subset plus the number of
     * source rows that could not be represented.
     *
     * Custom ring sounds are device-local URI grants, so `soundPath` is cleared
     * rather than exported. Terminal doses may outlive their rule; a `PENDING`
     * dose may not, because the first policy pass after import would delete it.
     */
    fun read(db: SQLiteDatabase): BackupRead {
        var skipped = 0
        val overrides = readOverrides(db) { skipped++ }

        val pills =
            db.rawQuery("SELECT * FROM pills ORDER BY created_at, id", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val stored =
                            runCatching {
                                BackupPill(
                                    pill = cursor.toPill().copy(soundPath = null),
                                    createdAt =
                                        Instant.ofEpochMilli(
                                            cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                                        ),
                                )
                            }.getOrNull()
                        if (stored != null && stored.isRestorable()) {
                            add(stored)
                        } else {
                            skipped++
                        }
                    }
                }
            }

        val knownPills = pills.mapTo(mutableSetOf()) { it.pill.id }
        val rules =
            db.rawQuery("SELECT * FROM alarm_rules ORDER BY id", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id =
                            runCatching {
                                cursor.getLong(cursor.getColumnIndexOrThrow("id"))
                            }.getOrNull()
                        val rule =
                            runCatching {
                                cursor.toAlarmRule(
                                    if (id == null) emptyMap() else overrides[id].orEmpty(),
                                )
                            }.getOrNull()
                        if (rule != null && rule.isRestorable(knownPills)) {
                            add(rule)
                        } else {
                            skipped++
                        }
                    }
                }
            }

        val keptRuleIds = rules.mapTo(mutableSetOf()) { it.id }
        skipped += overrides.filterKeys { it !in keptRuleIds }.values.sumOf { it.size }

        val ruleOwners = rules.associate { it.id to it.pillId }
        val doses =
            db.rawQuery("SELECT * FROM doses ORDER BY id", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val dose = runCatching { cursor.toDose() }.getOrNull()
                        if (dose != null && dose.isRestorable(ruleOwners)) {
                            add(dose)
                        } else {
                            skipped++
                        }
                    }
                }
            }

        return BackupRead(
            database = BackupDatabase(pills = pills, rules = rules, doses = doses),
            skippedRows = skipped,
        )
    }

    fun replace(
        db: SQLiteDatabase,
        database: BackupDatabase,
    ) {
        db.delete("doses", null, null)
        db.delete("day_overrides", null, null)
        db.delete("alarm_rules", null, null)
        db.delete("pills", null, null)
        for (stored in database.pills) {
            db.insertOrThrow(
                "pills",
                null,
                pillValues(
                    pill = stored.pill,
                    createdAt = stored.createdAt.toEpochMilli(),
                    includeId = true,
                ),
            )
        }
        for (rule in database.rules) {
            db.insertOrThrow("alarm_rules", null, ruleValues(rule, includeId = true))
            for ((day, time) in rule.overrides) {
                db.insertOrThrow("day_overrides", null, overrideValues(rule.id, day, time))
            }
        }
        for (dose in database.doses) {
            db.insertOrThrow("doses", null, doseValues(dose, includeId = true))
        }
    }
}
