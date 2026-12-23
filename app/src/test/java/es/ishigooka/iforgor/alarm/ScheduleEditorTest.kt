package es.ishigooka.iforgor.alarm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillEdit
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class ScheduleEditorTest {
    private lateinit var db: Db
    private lateinit var repository: PillsRepository

    private class FakeReconciler(
        private val throwOnReconcile: Boolean = false,
    ) : ScheduleReconciler {
        var calls = 0
        var removedDoseIds: List<Long>? = null

        override suspend fun onScheduleChanged() {
            calls++
            if (throwOnReconcile) error("reconcile failed")
        }

        override suspend fun onDoseHistoryDeleted(doseIds: LongArray) {
            calls++
            removedDoseIds = doseIds.toList()
            if (throwOnReconcile) error("reconcile failed")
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

    private fun edit(name: String = "Aspirin") =
        PillEdit(
            name = name,
            unitsPerDose = 1,
            rules = listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
        )

    @Test
    fun `R8 saving an edit commits the pill and reconciles exactly once`() =
        runBlocking {
            val reconciler = FakeReconciler()

            val outcome = ScheduleEditor(repository, reconciler).savePill(edit())

            assertTrue(outcome is WriteOutcome.Saved)
            assertEquals(1, reconciler.calls)
            assertEquals(
                "Aspirin",
                repository
                    .current()
                    .pills
                    .single()
                    .name,
            )
        }

    @Test
    fun `R8 deleting a pill reconciles exactly once after the commit`() =
        runBlocking {
            val id =
                (ScheduleEditor(repository, FakeReconciler()).savePill(edit()) as WriteOutcome.Saved)
                    .pillId
            val reconciler = FakeReconciler()

            val outcome = ScheduleEditor(repository, reconciler).deletePill(id)

            assertEquals(WriteOutcome.Saved(id), outcome)
            assertEquals(1, reconciler.calls)
            assertTrue(repository.current().pills.isEmpty())
        }

    @Test
    fun `R8 deleting a pill with history removes terminal doses and reports them`() =
        runBlocking {
            val id =
                (ScheduleEditor(repository, FakeReconciler()).savePill(edit()) as WriteOutcome.Saved)
                    .pillId
            repository.refresh()
            val rule = repository.current().rules.single()
            val at = Instant.parse("2026-12-07T07:00:00Z")
            val dose = requireNotNull(repository.ensureDose(rule, at, ZoneId.systemDefault()))
            repository.markTaken(dose.id, at)
            val reconciler = FakeReconciler()

            val outcome =
                ScheduleEditor(repository, reconciler).deletePill(id, deleteHistory = true)

            assertEquals(WriteOutcome.Saved(id), outcome)
            assertEquals(1, reconciler.calls)
            assertEquals(listOf(dose.id), reconciler.removedDoseIds)
            assertTrue(repository.current().doses.isEmpty())
        }

    @Test
    fun `R8 a failed write reports Failed and does not reconcile`() =
        runBlocking {
            val reconciler = FakeReconciler()

            val outcome =
                ScheduleEditor(repository, reconciler)
                    .savePill(edit().copy(pillId = 999_999L))

            assertTrue(outcome is WriteOutcome.Failed)
            assertEquals(0, reconciler.calls)
            assertTrue(repository.current().pills.isEmpty())
        }

    @Test
    fun `R8 a reconcile failure is reported but the rows stay committed`() =
        runBlocking {
            val reconciler = FakeReconciler(throwOnReconcile = true)

            val outcome = ScheduleEditor(repository, reconciler).savePill(edit())

            assertTrue(outcome is WriteOutcome.SavedNotArmed)
            assertEquals(1, reconciler.calls)
            assertEquals(
                "Aspirin",
                repository
                    .current()
                    .pills
                    .single()
                    .name,
            )
            assertEquals(1, repository.current().rules.size)
        }
}
