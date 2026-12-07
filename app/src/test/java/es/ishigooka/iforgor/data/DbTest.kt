package es.ishigooka.iforgor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    fun `P6 schema is version 1`() {
        assertEquals(1, db.readableDatabase.version)
    }

    @Test
    fun `P10 schema upgrade fails instead of dropping data`() {
        val database = db.writableDatabase
        assertThrows(IllegalStateException::class.java) {
            db.onUpgrade(database, 1, 2)
        }
    }
}
