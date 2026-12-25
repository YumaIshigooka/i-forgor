package es.ishigooka.iforgor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.SnapshotReadState
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class SnapshotReadStateTest {
    private lateinit var db: Db
    private val readScope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var repo: PillsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null)
        repo = PillsRepository(db, AppTime.Default, readScope = readScope)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun tableSql(name: String): String =
        db.writableDatabase
            .rawQuery(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?",
                arrayOf(name),
            ).use { cursor ->
                check(cursor.moveToFirst())
                cursor.getString(0)
            }

    @Test
    fun `a fresh source is loading and a barrier read reports loaded`() =
        runBlocking {
            assertEquals(SnapshotReadState.Loading, repo.readState.value)

            repo.refresh()

            assertEquals(SnapshotReadState.Loaded, repo.readState.value)
        }

    @Test
    fun `a failed read keeps the snapshot and the next display read recovers`() =
        runBlocking {
            repo.savePill(Pill(name = "Aspirin"), emptyList())
            val ddl = tableSql("alarm_rules")
            db.writableDatabase.execSQL("DROP TABLE alarm_rules")

            repo.refreshDisplay().join()

            assertEquals(SnapshotReadState.Failed, repo.readState.value)
            assertEquals(
                listOf("Aspirin"),
                repo.snapshot.value.pills
                    .map { it.name },
            )

            db.writableDatabase.execSQL(ddl)
            repo.refreshDisplay().join()

            assertEquals(SnapshotReadState.Loaded, repo.readState.value)
            assertEquals(
                listOf("Aspirin"),
                repo.snapshot.value.pills
                    .map { it.name },
            )
        }

    @Test
    fun `a failed barrier read reports failed for every reader`() =
        runBlocking {
            db.writableDatabase.execSQL("DROP TABLE alarm_rules")

            val failure = runCatching { repo.refresh() }.exceptionOrNull()

            assertNotNull(failure)
            assertEquals(SnapshotReadState.Failed, repo.readState.value)
        }

    @Test
    fun `display reads in flight share one job`() {
        val held = CoroutineScope(HeldDispatcher())
        val heldRepo = PillsRepository(db, AppTime.Default, readScope = held)

        val first = heldRepo.refreshDisplay()
        val second = heldRepo.refreshDisplay()

        assertSame(first, second)

        first.cancel()
        val third = heldRepo.refreshDisplay()
        assertNotSame(first, third)
        third.cancel()
    }

    private class HeldDispatcher : CoroutineDispatcher() {
        override fun dispatch(
            context: CoroutineContext,
            block: java.lang.Runnable,
        ) = Unit
    }
}
