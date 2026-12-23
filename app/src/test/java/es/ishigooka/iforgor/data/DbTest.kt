package es.ishigooka.iforgor.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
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
    fun `P27 a real v1 database upgrades and gets the scheduled index`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "v1-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL("CREATE TABLE doses (id INTEGER PRIMARY KEY, scheduled_at INTEGER)")
            v1.version = 1
        }

        val upgraded = Db(context, name)
        try {
            assertEquals(3, upgraded.readableDatabase.version)
            val exists =
                upgraded.readableDatabase
                    .rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type='index' AND name='idx_doses_scheduled'",
                        null,
                    ).use { it.moveToFirst() }
            assertTrue(exists)
            assertTrue(hasDosesColumn(upgraded.readableDatabase, "archived_pill_name"))
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `P27 a real v2 database gains the archived pill name column`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "v2-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()

        SQLiteDatabase.openOrCreateDatabase(file, null).use { v2 ->
            v2.execSQL("CREATE TABLE doses (id INTEGER PRIMARY KEY, scheduled_at INTEGER)")
            v2.execSQL("INSERT INTO doses (id, scheduled_at) VALUES (1, 2)")
            v2.version = 2
        }

        val upgraded = Db(context, name)
        try {
            assertEquals(3, upgraded.readableDatabase.version)
            assertTrue(hasDosesColumn(upgraded.readableDatabase, "archived_pill_name"))
            val preserved =
                upgraded.readableDatabase
                    .rawQuery("SELECT scheduled_at FROM doses WHERE id = 1", null)
                    .use { cursor ->
                        cursor.moveToFirst()
                        cursor.getLong(0)
                    }
            assertEquals(2L, preserved)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    private fun hasDosesColumn(
        database: SQLiteDatabase,
        column: String,
    ): Boolean =
        database.rawQuery("PRAGMA table_info(doses)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == column) found = true
            }
            found
        }
}
