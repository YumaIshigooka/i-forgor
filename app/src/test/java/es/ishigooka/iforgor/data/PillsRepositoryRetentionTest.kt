package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillsRepositoryRetentionTest {
    private lateinit var db: Db
    private lateinit var repo: PillsRepository
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val today: LocalDate = LocalDate.of(2026, 12, 16)
    private val clock: Clock = Clock.fixed(today.atTime(12, 0).atZone(zone).toInstant(), zone)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null)
        repo = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** The rule starts early enough to cover every dose date used here. */
    private fun pillWithRule(): Pair<Long, AlarmRule> =
        runBlocking {
            val id =
                repo.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = today.minusDays(90))),
                )
            repo.refresh()
            id to repo.current().rules.single()
        }

    private fun ensureDose(
        rule: AlarmRule,
        date: LocalDate,
    ): Long =
        runBlocking {
            requireNotNull(
                repo.ensureDose(rule, date.atTime(8, 0).atZone(zone).toInstant(), zone),
            ).id
        }

    private fun terminal(
        doseId: Long,
        status: DoseStatus,
    ) {
        db.writableDatabase.execSQL(
            "UPDATE doses SET status = ?, acted_at = ? WHERE id = ?",
            arrayOf<Any>(status.name, clock.instant().toEpochMilli(), doseId),
        )
    }

    private fun count(table: String): Int =
        db.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    @Test
    fun `terminal doses outside the window are not loaded but stay in the database`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            val inside = ensureDose(rule, today.minusDays(30))
            val outside = ensureDose(rule, today.minusDays(31))
            terminal(inside, DoseStatus.TAKEN)
            terminal(outside, DoseStatus.TAKEN)

            repo.refresh()

            assertEquals(
                setOf(inside),
                repo
                    .current()
                    .doses
                    .map { it.id }
                    .toSet(),
            )
            assertEquals(2, count("doses"))
        }

    @Test
    fun `pending and snoozed doses stay regardless of age`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            val pending = ensureDose(rule, today.minusDays(60))
            val snoozed = ensureDose(rule, today.minusDays(90))
            db.writableDatabase.execSQL(
                "UPDATE doses SET snoozed_until = ? WHERE id = ?",
                arrayOf<Any>(clock.instant().plusSeconds(600).toEpochMilli(), snoozed),
            )

            repo.refresh()

            assertEquals(
                setOf(pending, snoozed),
                repo
                    .current()
                    .doses
                    .map { it.id }
                    .toSet(),
            )
            assertTrue(repo.current().doses.all { it.status == DoseStatus.PENDING })
        }

    @Test
    fun `a first dose write on a fresh repository loads pills and rules`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            val fresh = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())

            requireNotNull(fresh.ensureDose(rule, today.atTime(8, 0).atZone(zone).toInstant(), zone))

            assertEquals(1, fresh.current().pills.size)
            assertEquals(1, fresh.current().rules.size)
            assertEquals(1, fresh.current().doses.size)
        }

    @Test
    fun `an ISO-shaped invalid date inside the window is counted as corrupt`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            db.writableDatabase.insertOrThrow(
                "doses",
                null,
                ContentValues().apply {
                    put("rule_id", rule.id)
                    put("pill_id", rule.pillId)
                    put("local_date", "2026-12-32")
                    put("scheduled_at", clock.instant().toEpochMilli())
                    put("status", DoseStatus.TAKEN.name)
                    put("auto_snooze_count", 0)
                    put("snooze_count", 0)
                },
            )

            repo.refresh()

            assertEquals(1, repo.current().corruptRows)
            assertTrue(rule.id in repo.current().corruptRuleIds)
        }

    @Test
    fun `an invalid terminal date older than the window is outside the corruption scope`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            db.writableDatabase.insertOrThrow(
                "doses",
                null,
                ContentValues().apply {
                    put("rule_id", rule.id)
                    put("pill_id", rule.pillId)
                    put("local_date", "2020-02-30")
                    put("scheduled_at", clock.instant().toEpochMilli())
                    put("status", DoseStatus.TAKEN.name)
                    put("auto_snooze_count", 0)
                    put("snooze_count", 0)
                },
            )

            repo.refresh()

            assertTrue(repo.current().doses.isEmpty())
            assertEquals(0, repo.current().corruptRows)
        }

    @Test
    fun `the window query is index bounded`() {
        val cutoff = today.minusDays(PillsRepository.DOSE_RETENTION_DAYS.toLong()).toString()
        val plan =
            db.readableDatabase
                .rawQuery(
                    "EXPLAIN QUERY PLAN $DOSE_WINDOW_SQL",
                    arrayOf(DoseStatus.PENDING.name, cutoff, DoseStatus.PENDING.name),
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) add(cursor.getString(3))
                    }
                }

        assertTrue(plan.toString(), plan.none { it.contains("SCAN doses") })
        assertTrue(plan.toString(), plan.any { it.contains("idx_doses_status_scheduled") })
        assertTrue(plan.toString(), plan.any { it.contains("idx_doses_local_date") })
    }

    @Test
    fun `a corrupt old-date dose is still counted`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            db.writableDatabase.insertOrThrow(
                "doses",
                null,
                ContentValues().apply {
                    put("rule_id", rule.id)
                    put("pill_id", rule.pillId)
                    put("local_date", "not-a-date")
                    put("scheduled_at", clock.instant().toEpochMilli())
                    put("status", DoseStatus.TAKEN.name)
                    put("auto_snooze_count", 0)
                    put("snooze_count", 0)
                },
            )

            repo.refresh()

            assertEquals(1, repo.current().corruptRows)
            assertTrue(rule.id in repo.current().corruptRuleIds)
        }

    @Test
    fun `a dose write keeps pill and rule corruption`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            val doseId = ensureDose(rule, today)
            db.writableDatabase.execSQL(
                "UPDATE alarm_rules SET start_date = 'not-a-date' WHERE id = ?",
                arrayOf(rule.id),
            )
            repo.refresh()
            assertEquals(1, repo.current().corruptRows)

            assertTrue(repo.markTaken(doseId, clock.instant()))

            assertEquals(
                DoseStatus.TAKEN,
                repo
                    .current()
                    .doses
                    .single { it.id == doseId }
                    .status,
            )
            assertEquals(1, repo.current().corruptRows)
            assertEquals(setOf(rule.id), repo.current().corruptRuleIds)
        }

    @Test
    fun `generation advances on writes but not on reads or an idempotent ensure`() =
        runBlocking {
            val initial = repo.generation.value
            val (_, rule) = pillWithRule()
            val afterPill = repo.generation.value
            assertTrue(afterPill > initial)

            repo.refresh()
            assertEquals(afterPill, repo.generation.value)
            repo.dayRange(today.minusDays(1), today.plusDays(1))
            assertEquals(afterPill, repo.generation.value)

            val dose = ensureDose(rule, today)
            val afterDose = repo.generation.value
            assertTrue(afterDose > afterPill)

            assertEquals(dose, ensureDose(rule, today))
            assertEquals(afterDose, repo.generation.value)

            assertTrue(repo.markTaken(dose, clock.instant()))
            assertTrue(repo.generation.value > afterDose)
        }

    @Test
    fun `an aged terminal write advances generation while the snapshot stays equal`() =
        runBlocking {
            val (_, rule) = pillWithRule()
            val oldDate = today.minusDays(60)
            val oldDose = ensureDose(rule, oldDate)
            terminal(oldDose, DoseStatus.MISSED)
            repo.refresh()
            assertTrue(repo.current().doses.none { it.id == oldDose })

            val beforeSnapshot = repo.current()
            val beforeGeneration = repo.generation.value

            assertTrue(repo.markTaken(oldDose, clock.instant()))

            assertEquals(beforeSnapshot, repo.current())
            assertTrue(repo.generation.value > beforeGeneration)
            assertEquals(
                DoseStatus.TAKEN,
                repo
                    .dayRange(oldDate, oldDate)
                    .doses
                    .single()
                    .status,
            )
        }
}
