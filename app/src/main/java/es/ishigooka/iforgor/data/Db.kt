package es.ishigooka.iforgor.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Hand-written SQLite schema. No Room, no annotation processor.
 *
 * `doses` deliberately has no foreign key to `alarm_rules`/`pills`: dose
 * history must survive deleting a rule or a pill. `alarm_rules` and
 * `day_overrides` do cascade, so saving a pill stays a single transaction.
 */
class Db(
    context: Context,
    name: String? = DB_NAME,
) : SQLiteOpenHelper(context, name, null, VERSION) {
    init {
        // Recommended by the SQLite performance guide; applies before the DB opens.
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_PILLS)
        db.execSQL(CREATE_RULES)
        db.execSQL(CREATE_OVERRIDES)
        db.execSQL(CREATE_DOSES)
        db.execSQL(CREATE_DOSES_DATE_INDEX)
        db.execSQL(CREATE_DOSES_PILL_INDEX)
        db.execSQL(CREATE_DOSES_STATUS_INDEX)
        db.execSQL(CREATE_DOSES_SCHEDULED_INDEX)
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) {
        var version = oldVersion
        if (version < 2) {
            db.execSQL(CREATE_DOSES_SCHEDULED_INDEX)
            version = 2
        }
        if (version < 3) {
            db.execSQL(ADD_DOSES_ARCHIVED_PILL_NAME)
            version = 3
        }
        check(version == newVersion) {
            "No migration from schema v$oldVersion to v$newVersion"
        }
    }

    companion object {
        const val DB_NAME = "iforgor.db"
        const val VERSION = 3

        private const val CREATE_PILLS = """
            CREATE TABLE pills (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                strength TEXT,
                notes TEXT,
                color_argb INTEGER NOT NULL,
                stock_count INTEGER,
                units_per_dose INTEGER NOT NULL DEFAULT 1,
                sound_path TEXT,
                ring_style TEXT,
                active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
        """

        private const val CREATE_RULES = """
            CREATE TABLE alarm_rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                pill_id INTEGER NOT NULL,
                default_minutes INTEGER NOT NULL
                    CHECK (default_minutes BETWEEN 0 AND 1439),
                enabled INTEGER NOT NULL DEFAULT 1,
                start_date TEXT,
                end_date TEXT,
                FOREIGN KEY (pill_id) REFERENCES pills(id) ON DELETE CASCADE
            )
        """

        private const val CREATE_OVERRIDES = """
            CREATE TABLE day_overrides (
                rule_id INTEGER NOT NULL,
                day_of_week INTEGER NOT NULL
                    CHECK (day_of_week BETWEEN 1 AND 7),
                minutes INTEGER NOT NULL
                    CHECK (minutes BETWEEN 0 AND 1439),
                PRIMARY KEY (rule_id, day_of_week),
                FOREIGN KEY (rule_id) REFERENCES alarm_rules(id) ON DELETE CASCADE
            )
        """

        private const val CREATE_DOSES = """
            CREATE TABLE doses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                rule_id INTEGER NOT NULL,
                pill_id INTEGER NOT NULL,
                archived_pill_name TEXT,
                local_date TEXT NOT NULL,
                scheduled_at INTEGER NOT NULL,
                status TEXT NOT NULL
                    CHECK (status IN ('PENDING','TAKEN','SKIPPED','MISSED')),
                acted_at INTEGER,
                snoozed_until INTEGER,
                auto_snooze_count INTEGER NOT NULL DEFAULT 0
                    CHECK (auto_snooze_count >= 0),
                snooze_count INTEGER NOT NULL DEFAULT 0
                    CHECK (snooze_count >= 0),
                UNIQUE (rule_id, local_date)
            )
        """

        private const val CREATE_DOSES_DATE_INDEX =
            "CREATE INDEX idx_doses_local_date ON doses(local_date)"

        private const val CREATE_DOSES_PILL_INDEX =
            "CREATE INDEX idx_doses_pill_date ON doses(pill_id, local_date)"

        private const val CREATE_DOSES_STATUS_INDEX =
            "CREATE INDEX idx_doses_status_scheduled ON doses(status, scheduled_at)"

        private const val CREATE_DOSES_SCHEDULED_INDEX =
            "CREATE INDEX idx_doses_scheduled ON doses(scheduled_at)"

        private const val ADD_DOSES_ARCHIVED_PILL_NAME =
            "ALTER TABLE doses ADD COLUMN archived_pill_name TEXT"
    }
}
