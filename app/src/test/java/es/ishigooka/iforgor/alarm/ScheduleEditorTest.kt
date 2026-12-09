package es.ishigooka.iforgor.alarm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ScheduleEditorTest {
    private lateinit var db: Db
    private lateinit var repository: PillsRepository

    private class FakeReconciler : ScheduleReconciler {
        var calls = 0

        override suspend fun onScheduleChanged() {
            calls++
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null)
        repository = PillsRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun pill() = Pill(name = "Aspirin")

    @Test
    fun `R8 saving a schedule reconciles exactly once after the write`() =
        runBlocking {
            val reconciler = FakeReconciler()
            val editor = ScheduleEditor(repository, reconciler)

            editor.savePill(pill(), listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))))

            assertEquals(1, reconciler.calls)
            assertEquals(1, repository.current().pills.size)
            assertEquals(1, repository.current().rules.size)
        }

    @Test
    fun `R8 deleting a schedule reconciles exactly once after the write`() =
        runBlocking {
            val pillId =
                repository.savePill(
                    pill(),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
                )
            val reconciler = FakeReconciler()
            val editor = ScheduleEditor(repository, reconciler)

            editor.deletePill(pillId)

            assertEquals(1, reconciler.calls)
            assertTrue(repository.current().pills.isEmpty())
        }

    @Test
    fun `R8 a failed write does not reconcile`() =
        runBlocking {
            val reconciler = FakeReconciler()
            val editor = ScheduleEditor(repository, reconciler)

            assertThrows(NoSuchElementException::class.java) {
                runBlocking {
                    editor.savePill(pill(), listOf(AlarmRule(id = 999_999L)))
                }
            }

            assertEquals(0, reconciler.calls)
        }
}
