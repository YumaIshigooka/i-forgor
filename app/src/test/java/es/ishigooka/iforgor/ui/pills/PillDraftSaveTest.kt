package es.ishigooka.iforgor.ui.pills

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.alarm.ScheduleEditor
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillDraftSaveTest {
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var editor: ScheduleEditor
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null) // in-memory
        repository = PillsRepository(db)
        editor = ScheduleEditor(repository) { }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `P1 a draft saves the pill and its reminders through the editor seam`() =
        runBlocking {
            val draft =
                PillDraft
                    .blank()
                    .copy(
                        name = "Aspirin",
                        strength = "100 mg",
                        units = "2",
                        reminders =
                            listOf(
                                ReminderDraft(time = LocalTime.of(20, 0)),
                                ReminderDraft(time = LocalTime.of(8, 0)),
                            ),
                    )

            val id = editor.savePill(draft.toPill(), draft.toRules(pillId = 0L))

            val snapshot = repository.current()
            assertEquals(id, snapshot.pills.single().id)
            assertEquals("Aspirin", snapshot.pills.single().name)
            assertEquals(2, snapshot.pills.single().unitsPerDose)
            assertEquals(
                listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)),
                snapshot.rules.map { it.defaultTime }.sorted(),
            )
            assertTrue(snapshot.rules.all { it.pillId == id })
        }

    @Test
    fun `P7 editing a time through the editor drops the pending dose`() =
        runBlocking {
            val id =
                editor.savePill(
                    PillDraft.blank().copy(name = "Aspirin").toPill(),
                    PillDraft.blank().copy(name = "Aspirin").toRules(pillId = 0L),
                )
            val rule = repository.current().rules.single()
            repository.ensureDose(rule, Instant.parse("2026-12-10T07:00:00Z"), zone)
            assertEquals(1, repository.current().doses.size)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(reminders = listOf(ReminderDraft(id = rule.id, time = LocalTime.of(9, 0))))

            editor.savePill(draft.toPill(), draft.toRules(pillId = id))

            assertTrue(repository.current().doses.isEmpty())
            assertEquals(
                LocalTime.of(9, 0),
                repository
                    .current()
                    .rules
                    .single()
                    .defaultTime,
            )
        }

    @Test
    fun `editing a name keeps the rule id and the unexposed override window`() =
        runBlocking {
            val overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 0))
            val startDate = LocalDate.of(2026, 1, 1)
            val id =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(
                        AlarmRule(
                            defaultTime = LocalTime.of(8, 0),
                            overrides = overrides,
                            startDate = startDate,
                        ),
                    ),
                )
            repository.refresh()
            val ruleId =
                repository
                    .current()
                    .rules
                    .single()
                    .id

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(name = "Aspirin 100")
            editor.savePill(draft.toPill(), draft.toRules(pillId = id))

            val saved = repository.current().rules.single()
            assertEquals(ruleId, saved.id)
            assertEquals(overrides, saved.overrides)
            assertEquals(startDate, saved.startDate)
            assertEquals(
                "Aspirin 100",
                repository
                    .current()
                    .pills
                    .single()
                    .name,
            )
        }
}
