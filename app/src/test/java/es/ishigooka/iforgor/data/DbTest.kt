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
    fun `P6 schema is version 2`() {
        assertEquals(2, db.readableDatabase.version)
    }

    @Test
    fun `P10 unknown schema upgrade fails instead of dropping data`() {
        val database = db.writableDatabase
        assertThrows(IllegalStateException::class.java) {
            db.onUpgrade(database, 2, 3)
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
            assertEquals(2, upgraded.readableDatabase.version)
            val exists =
                upgraded.readableDatabase
                    .rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type='index' AND name='idx_doses_scheduled'",
                        null,
                    ).use { it.moveToFirst() }
            assertTrue(exists)
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }
}
