package es.ishigooka.iforgor.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DbTest {
    private lateinit var db: Db

    @Before
    fun setUp() {
        db = Db(ApplicationProvider.getApplicationContext<Context>(), name = null)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `P6 schema is version 3`() {
        assertEquals(3, db.readableDatabase.version)
    }

    @Test
    fun `P10 unknown schema upgrade fails instead of dropping data`() {
        val database = db.writableDatabase
        assertThrows(IllegalStateException::class.java) {
            db.onUpgrade(database, 3, 4)
        }
    }

    @Test
    fun `P27 a real v1 database upgrades to the fresh v3 schema`() {
        upgradeAndCompare(version = 1)
    }

    @Test
    fun `P27 a real v2 database upgrades to the fresh v3 schema`() {
        upgradeAndCompare(version = 2)
    }

    private fun upgradeAndCompare(version: Int) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "legacy-v$version-${System.nanoTime()}.db"
        createLegacy(context, name, version)

        val upgraded = Db(context, name)
        try {
            assertEquals(3, upgraded.readableDatabase.version)
            assertEquals(
                schemaFingerprint(db.readableDatabase),
                schemaFingerprint(upgraded.readableDatabase),
            )
            val preserved =
                upgraded.readableDatabase
                    .rawQuery("SELECT status, archived_pill_name FROM doses WHERE id = 1", null)
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        cursor.getString(0) to cursor.getString(1)
                    }
            assertEquals("TAKEN", preserved.first)
            assertNull(preserved.second)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    private fun createLegacy(
        context: Context,
        name: String,
        version: Int,
    ) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { legacy ->
            legacySchema().forEach { legacy.execSQL(it) }
            if (version == 1) legacy.execSQL("DROP INDEX idx_doses_scheduled")
            legacy.execSQL(
                "INSERT INTO doses (id, rule_id, pill_id, local_date, scheduled_at, status, acted_at) " +
                    "VALUES (1, 1, 1, '2026-12-07', 2, 'TAKEN', 3)",
            )
            legacy.version = version
        }
    }

    /**
     * The real v2 schema. v1 is the same schema without `idx_doses_scheduled`.
     * A migration test must compare full shapes, not only the new column:
     * `ALTER TABLE` appends the column in a different physical position.
     */
    private fun legacySchema(): List<String> =
        listOf(
            """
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
            """.trimIndent(),
            """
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
            """.trimIndent(),
            """
            CREATE TABLE day_overrides (
                rule_id INTEGER NOT NULL,
                day_of_week INTEGER NOT NULL
                    CHECK (day_of_week BETWEEN 1 AND 7),
                minutes INTEGER NOT NULL
                    CHECK (minutes BETWEEN 0 AND 1439),
                PRIMARY KEY (rule_id, day_of_week),
                FOREIGN KEY (rule_id) REFERENCES alarm_rules(id) ON DELETE CASCADE
            )
            """.trimIndent(),
            """
            CREATE TABLE doses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                rule_id INTEGER NOT NULL,
                pill_id INTEGER NOT NULL,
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
            """.trimIndent(),
            "CREATE INDEX idx_doses_local_date ON doses(local_date)",
            "CREATE INDEX idx_doses_pill_date ON doses(pill_id, local_date)",
            "CREATE INDEX idx_doses_status_scheduled ON doses(status, scheduled_at)",
            "CREATE INDEX idx_doses_scheduled ON doses(scheduled_at)",
        )

    /**
     * Columns and indexes compared by name, not physical position: an upgraded
     * table can have a different column order from a freshly created one.
     */
    private fun schemaFingerprint(database: SQLiteDatabase): Map<String, List<String>> {
        val tables =
            database
                .rawQuery(
                    "SELECT name FROM sqlite_master " +
                        "WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                    null,
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
        return tables.associateWith { table ->
            val columns =
                database.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                    buildList {
                        val name = cursor.getColumnIndexOrThrow("name")
                        val type = cursor.getColumnIndexOrThrow("type")
                        val notNull = cursor.getColumnIndexOrThrow("notnull")
                        val default = cursor.getColumnIndexOrThrow("dflt_value")
                        val primaryKey = cursor.getColumnIndexOrThrow("pk")
                        while (cursor.moveToNext()) {
                            add(
                                "column ${cursor.getString(name)}|${cursor.getString(type)}|" +
                                    "${cursor.getInt(notNull)}|${cursor.getString(default)}|" +
                                    "${cursor.getInt(primaryKey)}",
                            )
                        }
                    }.sorted()
                }
            val indexes =
                database.rawQuery("PRAGMA index_list($table)", null).use { cursor ->
                    buildList {
                        val name = cursor.getColumnIndexOrThrow("name")
                        val unique = cursor.getColumnIndexOrThrow("unique")
                        val origin = cursor.getColumnIndexOrThrow("origin")
                        while (cursor.moveToNext()) {
                            add(
                                "index ${cursor.getString(name)}|${cursor.getInt(unique)}|" +
                                    cursor.getString(origin),
                            )
                        }
                    }.sorted()
                }
            columns + indexes
        }
    }
}
