package es.ishigooka.iforgor.ui.pills

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.alarm.ScheduleEditor
import es.ishigooka.iforgor.alarm.WriteOutcome
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.PillEdit
import es.ishigooka.iforgor.domain.RingStyle
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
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
    private val clock: Clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), zone)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null) // in-memory
        repository = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())
        editor = ScheduleEditor(repository) { }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun savedId(outcome: WriteOutcome): Long = (outcome as WriteOutcome.Saved).pillId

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
                        rules =
                            listOf(
                                AlarmRule(defaultTime = LocalTime.of(20, 0)),
                                AlarmRule(defaultTime = LocalTime.of(8, 0)),
                            ),
                    )

            val outcome = editor.savePill(draft.toEdit())

            assertTrue(outcome is WriteOutcome.Saved)
            val snapshot = repository.current()
            assertEquals("Aspirin", snapshot.pills.single().name)
            assertEquals(2, snapshot.pills.single().unitsPerDose)
            assertEquals(
                listOf(LocalTime.of(8, 0), LocalTime.of(20, 0)),
                snapshot.rules.map { it.defaultTime },
            )
            assertTrue(snapshot.rules.all { it.pillId == snapshot.pills.single().id })
        }

    @Test
    fun `a new rule is stored with its first upcoming occurrence as the start`() =
        runBlocking {
            val draft =
                PillDraft
                    .blank()
                    .copy(
                        name = "Aspirin",
                        rules =
                            listOf(
                                AlarmRule(defaultTime = LocalTime.of(8, 0)),
                                AlarmRule(defaultTime = LocalTime.of(20, 0)),
                            ),
                    )

            editor.savePill(draft.toEdit())

            val rules = repository.current().rules
            assertEquals(LocalDate.of(2026, 12, 11), rules.single { it.defaultTime == LocalTime.of(8, 0) }.startDate)
            assertEquals(LocalDate.of(2026, 12, 10), rules.single { it.defaultTime == LocalTime.of(20, 0) }.startDate)
        }

    @Test
    fun `P7 editing a time through the editor drops the pending dose`() =
        runBlocking {
            val id = savedId(editor.savePill(PillDraft.blank().copy(name = "Aspirin").toEdit()))
            val rule = repository.current().rules.single()
            repository.ensureDose(rule, Instant.parse("2026-12-10T07:00:00Z"), zone)
            assertEquals(1, repository.current().doses.size)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(rules = listOf(rule.copy(defaultTime = LocalTime.of(9, 0))))

            editor.savePill(draft.toEdit())

            assertTrue(repository.current().doses.isEmpty())
            assertEquals(
                LocalTime.of(9, 0),
                repository
                    .current()
                    .rules
                    .single()
                    .defaultTime,
            )
            assertEquals(
                id,
                repository
                    .current()
                    .pills
                    .single()
                    .id,
            )
        }

    @Test
    fun `P7 changing a time keeps the rule overrides and window`() =
        runBlocking {
            val overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 0))
            val start = LocalDate.of(2026, 1, 1)
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(
                    AlarmRule(
                        defaultTime = LocalTime.of(8, 0),
                        overrides = overrides,
                        startDate = start,
                    ),
                ),
            )
            repository.refresh()
            val rule = repository.current().rules.single()

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(rules = listOf(rule.copy(defaultTime = LocalTime.of(9, 0))))
            editor.savePill(draft.toEdit())

            val saved = repository.current().rules.single()
            assertEquals(LocalTime.of(9, 0), saved.defaultTime)
            assertEquals(overrides, saved.overrides)
            assertEquals(start, saved.startDate)
        }

    @Test
    fun `an edit keeps the pill fields the form does not expose`() =
        runBlocking {
            val id =
                repository.savePill(
                    Pill(
                        name = "Aspirin",
                        colorArgb = 0xFF112233.toInt(),
                        stockCount = 12,
                        soundPath = "content://sounds/a.mp3",
                        ringStyle = RingStyle.NOTIFICATION,
                    ),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
                )
            repository.refresh()

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(name = "Aspirin 100")
            editor.savePill(draft.toEdit())

            val saved = repository.current().pills.single()
            assertEquals(id, saved.id)
            assertEquals("Aspirin 100", saved.name)
            assertEquals(0xFF112233.toInt(), saved.colorArgb)
            assertEquals(12, saved.stockCount)
            assertEquals("content://sounds/a.mp3", saved.soundPath)
            assertEquals(RingStyle.NOTIFICATION, saved.ringStyle)
        }

    @Test
    fun `an edit keeps an unreadable rule and its pending dose`() =
        runBlocking {
            val id =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
                )
            val writable = db.writableDatabase
            val corruptRuleId =
                writable.insertOrThrow(
                    "alarm_rules",
                    null,
                    ContentValues().apply {
                        put("pill_id", id)
                        put("default_minutes", 9 * 60)
                        put("enabled", 1)
                        put("start_date", "not-a-date")
                    },
                )
            writable.insertOrThrow(
                "doses",
                null,
                ContentValues().apply {
                    put("rule_id", corruptRuleId)
                    put("pill_id", id)
                    put("local_date", "2026-12-10")
                    put("scheduled_at", Instant.parse("2026-12-10T08:00:00Z").toEpochMilli())
                    put("status", "PENDING")
                    put("auto_snooze_count", 0)
                    put("snooze_count", 0)
                },
            )
            repository.refresh()
            assertEquals(1, repository.current().corruptRows)
            assertEquals(1, repository.current().rules.size)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(name = "Aspirin 100")
            editor.savePill(draft.toEdit())

            assertEquals(
                "Aspirin 100",
                repository
                    .current()
                    .pills
                    .single()
                    .name,
            )
            assertEquals(2, count("alarm_rules"))
            assertEquals(1, count("doses"))
        }

    @Test
    fun `removing a reminder deletes only that rule and its pending dose`() =
        runBlocking {
            savedId(
                editor.savePill(
                    PillDraft
                        .blank()
                        .copy(
                            name = "Aspirin",
                            rules =
                                listOf(
                                    AlarmRule(defaultTime = LocalTime.of(8, 0)),
                                    AlarmRule(defaultTime = LocalTime.of(20, 0)),
                                ),
                        ).toEdit(),
                ),
            )
            val rules = repository.current().rules
            val kept = rules.first { it.defaultTime == LocalTime.of(8, 0) }
            val removed = rules.first { it.defaultTime == LocalTime.of(20, 0) }
            repository.ensureDose(removed, Instant.parse("2026-12-10T19:00:00Z"), zone)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(rules = listOf(kept))
            editor.savePill(draft.toEdit(removedRuleIds = setOf(removed.id)))

            assertEquals(listOf(kept.id), repository.current().rules.map { it.id })
            assertTrue(repository.current().doses.isEmpty())
        }

    @Test
    fun `P1 a weekday override and course window survive a save`() =
        runBlocking {
            val overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 0))
            val start = LocalDate.of(2026, 1, 1)
            val end = LocalDate.of(2026, 2, 1)

            editor.savePill(
                PillDraft
                    .blank()
                    .copy(
                        name = "Aspirin",
                        rules =
                            listOf(
                                AlarmRule(
                                    defaultTime = LocalTime.of(8, 0),
                                    overrides = overrides,
                                    startDate = start,
                                    endDate = end,
                                ),
                            ),
                    ).toEdit(),
            )

            val saved = repository.current().rules.single()
            assertEquals(overrides, saved.overrides)
            assertEquals(start, saved.startDate)
            assertEquals(end, saved.endDate)
        }

    @Test
    fun `P1 ring style and sound survive a save and the sound can be cleared`() =
        runBlocking {
            editor.savePill(
                PillDraft
                    .blank()
                    .copy(
                        name = "Aspirin",
                        ringStyle = RingStyle.FULL_SCREEN,
                        soundPath = "content://sounds/a.mp3",
                    ).toEdit(),
            )

            val saved = repository.current().pills.single()
            assertEquals(RingStyle.FULL_SCREEN, saved.ringStyle)
            assertEquals("content://sounds/a.mp3", saved.soundPath)

            val changed =
                PillDraft
                    .from(saved, repository.current().rules)
                    .copy(ringStyle = RingStyle.NOTIFICATION, soundPath = null)
            editor.savePill(changed.toEdit())

            val after = repository.current().pills.single()
            assertEquals(RingStyle.NOTIFICATION, after.ringStyle)
            assertNull(after.soundPath)
        }

    @Test
    fun `P7 changing only a weekday override drops the pending dose`() =
        runBlocking {
            savedId(editor.savePill(PillDraft.blank().copy(name = "Aspirin").toEdit()))
            val rule = repository.current().rules.single()
            repository.ensureDose(rule, Instant.parse("2026-12-10T07:00:00Z"), zone)
            assertEquals(1, repository.current().doses.size)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(
                        rules =
                            listOf(
                                rule.copy(overrides = mapOf(DayOfWeek.SUNDAY to LocalTime.of(9, 0))),
                            ),
                    )
            editor.savePill(draft.toEdit())

            assertTrue(repository.current().doses.isEmpty())
            assertEquals(
                mapOf(DayOfWeek.SUNDAY to LocalTime.of(9, 0)),
                repository
                    .current()
                    .rules
                    .single()
                    .overrides,
            )
        }

    @Test
    fun `removing a weekday override clears it in storage`() =
        runBlocking {
            val overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 0))
            editor.savePill(
                PillDraft
                    .blank()
                    .copy(
                        name = "Aspirin",
                        rules = listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), overrides = overrides)),
                    ).toEdit(),
            )
            val rule = repository.current().rules.single()
            assertEquals(overrides, rule.overrides)

            val draft =
                PillDraft
                    .from(repository.current().pills.single(), repository.current().rules)
                    .copy(rules = listOf(rule.copy(overrides = emptyMap())))
            editor.savePill(draft.toEdit())

            assertTrue(
                repository
                    .current()
                    .rules
                    .single()
                    .overrides
                    .isEmpty(),
            )
        }

    @Test
    fun `a rule owned by another pill is refused`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Other"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
            )
            repository.refresh()
            val otherRule = repository.current().rules.single()

            val outcome =
                editor.savePill(
                    PillEdit(
                        name = "Aspirin",
                        rules =
                            listOf(
                                AlarmRule(
                                    id = otherRule.id,
                                    defaultTime = LocalTime.of(9, 0),
                                ),
                            ),
                    ),
                )

            assertTrue(outcome is WriteOutcome.Failed)
            assertEquals(listOf("Other"), repository.current().pills.map { it.name })
        }

    private fun count(table: String): Int =
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
}
