package es.ishigooka.iforgor.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import es.ishigooka.iforgor.domain.TimeoutDecision
import es.ishigooka.iforgor.read.Snapshot
import es.ishigooka.iforgor.read.SnapshotReadState
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
class PillsRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repo: PillsRepository
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val at: Instant = Instant.parse("2026-12-07T07:00:00Z") // 08:00 Madrid
    private val clock: Clock = Clock.fixed(at, zone)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null) // in-memory
        repo = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun pill(name: String = "Aspirin") =
        Pill(
            name = name,
            strength = "100 mg",
            stockCount = 30,
            ringStyle = RingStyle.NOTIFICATION,
            soundPath = "/sounds/aspirin.mp3",
        )

    private fun savePillWithRule(
        rule: AlarmRule = AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = at.atZone(zone).toLocalDate()),
    ): Pair<Long, AlarmRule> =
        runBlocking {
            val pillId = repo.savePill(pill(), listOf(rule))
            repo.refresh()
            pillId to
                repo.snapshot.value.rules
                    .single()
        }

    @Test
    fun `P1 pill rules and overrides round-trip`() =
        runBlocking {
            val rule =
                AlarmRule(
                    defaultTime = LocalTime.of(8, 0),
                    overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 0)),
                )
            val pillId = repo.savePill(pill(), listOf(rule))
            repo.refresh()

            val snapshot = repo.snapshot.value
            val savedPill = snapshot.pills.single()
            assertEquals(pillId, savedPill.id)
            assertEquals("Aspirin", savedPill.name)
            assertEquals("100 mg", savedPill.strength)
            assertEquals(30, savedPill.stockCount)
            assertEquals(RingStyle.NOTIFICATION, savedPill.ringStyle)
            assertEquals("/sounds/aspirin.mp3", savedPill.soundPath)

            val savedRule = snapshot.rules.single()
            assertEquals(LocalTime.of(8, 0), savedRule.defaultTime)
            assertEquals(LocalTime.of(10, 0), savedRule.overrides[DayOfWeek.SATURDAY])
        }

    @Test
    fun `R7 new rules are bounded at the write seam while legacy rules stay null`() =
        runBlocking {
            val pillId =
                repo.savePill(
                    pill(),
                    listOf(
                        AlarmRule(defaultTime = LocalTime.of(8, 0)),
                        AlarmRule(defaultTime = LocalTime.of(20, 0)),
                    ),
                )
            repo.refresh()
            val saved = repo.snapshot.value.rules
            assertEquals(LocalDate.of(2026, 12, 8), saved.single { it.defaultTime == LocalTime.of(8, 0) }.startDate)
            assertEquals(LocalDate.of(2026, 12, 7), saved.single { it.defaultTime == LocalTime.of(20, 0) }.startDate)

            repo.savePill(
                pill().copy(id = pillId),
                listOf(saved.single { it.defaultTime == LocalTime.of(8, 0) }.copy(startDate = null)),
            )
            repo.refresh()

            assertNull(
                repo.snapshot.value.rules
                    .single()
                    .startDate,
            )
        }

    @Test
    fun `P2 ensureDose is idempotent and the unique index rejects duplicates`(): Unit =
        runBlocking {
            val (_, rule) = savePillWithRule()

            val first = requireNotNull(repo.ensureDose(rule, at, zone))
            val second = requireNotNull(repo.ensureDose(rule, at, zone))
            assertEquals(first.id, second.id)
            assertEquals(1, repo.snapshot.value.doses.size)

            val duplicate =
                ContentValues().apply {
                    put("rule_id", rule.id)
                    put("pill_id", rule.pillId)
                    put("local_date", first.localDate.toString())
                    put("scheduled_at", at.toEpochMilli())
                    put("status", DoseStatus.PENDING.name)
                }
            assertThrows(SQLiteConstraintException::class.java) {
                db.writableDatabase.insertOrThrow("doses", null, duplicate)
            }
        }

    @Test
    fun `P3 snooze fields round-trip and manual resets auto count`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val until = at.plusSeconds(600)

            assertTrue(repo.snooze(dose.id, until, auto = true, expectedAutoSnoozeCount = 0, now = at))
            repo.refresh()
            var snoozed =
                repo.snapshot.value.doses
                    .single()
            assertEquals(DoseStatus.PENDING, snoozed.status)
            assertEquals(until, snoozed.snoozedUntil)
            assertEquals(1, snoozed.autoSnoozeCount)
            assertEquals(1, snoozed.snoozeCount)

            assertTrue(repo.snooze(dose.id, until.plusSeconds(600), auto = false, now = until))
            repo.refresh()
            snoozed =
                repo.snapshot.value.doses
                    .single()
            assertEquals(0, snoozed.autoSnoozeCount)
            assertEquals(2, snoozed.snoozeCount)
        }

    @Test
    fun `P4 removing a rule drops pending doses and keeps terminal history`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val taken = requireNotNull(repo.ensureDose(rule, at, zone))
            repo.markTaken(taken.id, at.plusSeconds(30))
            val pending = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))

            repo.savePill(pill().copy(id = pillId), emptyList())
            repo.refresh()

            assertTrue(
                repo.snapshot.value.rules
                    .isEmpty(),
            )
            val doses = repo.snapshot.value.doses
            assertEquals(1, doses.size)
            assertEquals(DoseStatus.TAKEN, doses.single().status)
            assertEquals(taken.id, doses.single().id)
            assertTrue(doses.none { it.id == pending.id })
        }

    @Test
    fun `P5 savePill rolls back the pill, rule and overrides on failure`() =
        runBlocking {
            val valid =
                AlarmRule(
                    defaultTime = LocalTime.of(8, 0),
                    overrides = mapOf(DayOfWeek.MONDAY to LocalTime.of(9, 0)),
                )
            val missing = AlarmRule(id = 999_999L, defaultTime = LocalTime.of(10, 0))

            assertThrows(NoSuchElementException::class.java) {
                runBlocking { repo.savePill(pill(), listOf(valid, missing)) }
            }
            repo.refresh()

            assertTrue(
                repo.snapshot.value.pills
                    .isEmpty(),
            )
            assertTrue(
                repo.snapshot.value.rules
                    .isEmpty(),
            )
            val overrides =
                db.readableDatabase
                    .rawQuery("SELECT COUNT(*) FROM day_overrides", null)
                    .use { cursor ->
                        cursor.moveToFirst()
                        cursor.getInt(0)
                    }
            assertEquals(0, overrides)
        }

    @Test
    fun `P7 changing a rule time drops its pending doses only`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val taken = requireNotNull(repo.ensureDose(rule, at, zone))
            repo.markTaken(taken.id, at.plusSeconds(30))
            val pending = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))

            repo.savePill(
                pill().copy(id = pillId),
                listOf(rule.copy(defaultTime = LocalTime.of(9, 0))),
            )
            repo.refresh()

            val doses = repo.snapshot.value.doses
            assertEquals(1, doses.size)
            assertEquals(DoseStatus.TAKEN, doses.single().status)
            assertEquals(taken.id, doses.single().id)
            assertEquals(
                LocalTime.of(9, 0),
                repo.snapshot.value.rules
                    .single()
                    .defaultTime,
            )
            assertTrue(doses.none { it.id == pending.id })
        }

    @Test
    fun `F3 a rule time edit drops the pending row before the policy runs`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val pending = requireNotNull(repo.ensureDose(rule, at, zone))

            repo.savePill(
                pill().copy(id = pillId),
                listOf(rule.copy(defaultTime = LocalTime.of(9, 0))),
            )
            val snapshot = repo.snapshot.value
            val plan =
                AlarmPolicy.evaluate(
                    now = at,
                    zone = zone,
                    settings = AlarmSettings(),
                    rules = snapshot.rules,
                    doses = snapshot.doses,
                )

            assertTrue(snapshot.doses.none { it.id == pending.id })
            assertTrue(plan.stale.isEmpty())
            assertTrue(plan.rescheduled.isEmpty())
        }

    @Test
    fun `P8 deleting a pill drops pending doses and cascades rules`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val pending = requireNotNull(repo.ensureDose(rule, at, zone))
            val taken = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            repo.markTaken(taken.id, at.plusSeconds(90_000))

            repo.deletePill(pillId)
            repo.refresh()

            val snapshot = repo.snapshot.value
            assertTrue(snapshot.pills.isEmpty())
            assertTrue(snapshot.rules.isEmpty())
            assertEquals(1, snapshot.doses.size)
            assertEquals(taken.id, snapshot.doses.single().id)
            assertEquals("Aspirin", snapshot.doses.single().archivedPillName)
            assertTrue(snapshot.doses.none { it.id == pending.id })
        }

    @Test
    fun `P8 deleting a pill with history removes every dose`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            requireNotNull(repo.ensureDose(rule, at, zone))
            val taken = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            repo.markTaken(taken.id, at.plusSeconds(90_000))

            repo.deletePill(pillId, deleteHistory = true)
            repo.refresh()

            val snapshot = repo.snapshot.value
            assertTrue(snapshot.pills.isEmpty())
            assertTrue(snapshot.rules.isEmpty())
            assertTrue(snapshot.doses.isEmpty())
        }

    @Test
    fun `P11 SQL metacharacters in user text are stored as data`() =
        runBlocking {
            val name = "St. John's wort'; DROP TABLE pills;--"
            val pillId = repo.savePill(pill(name), emptyList())
            repo.refresh()

            assertEquals(1, repo.snapshot.value.pills.size)
            assertEquals(
                name,
                repo.snapshot.value.pills
                    .single()
                    .name,
            )
            assertEquals(
                pillId,
                repo.snapshot.value.pills
                    .single()
                    .id,
            )

            repo.savePill(pill("Ibuprofen"), emptyList())
            repo.refresh()
            assertEquals(2, repo.snapshot.value.pills.size)
        }

    @Test
    fun `P49 a name above the backup limit is rejected on write`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repo.savePill(pill("x".repeat(Pill.MAX_NAME_LENGTH + 1)), emptyList())
            }
        }

        runBlocking { repo.refresh() }
        assertTrue(
            repo.snapshot.value.pills
                .isEmpty(),
        )
    }

    @Test
    fun `P12 disabling a rule drops pending doses and keeps terminal history`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val taken = requireNotNull(repo.ensureDose(rule, at, zone))
            repo.markTaken(taken.id, at.plusSeconds(30))
            val pending = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))

            repo.savePill(pill().copy(id = pillId), listOf(rule.copy(enabled = false)))
            repo.refresh()

            val savedRule =
                repo.snapshot.value.rules
                    .single()
            assertFalse(savedRule.enabled)
            val doses = repo.snapshot.value.doses
            assertEquals(1, doses.size)
            assertEquals(DoseStatus.TAKEN, doses.single().status)
            assertTrue(doses.none { it.id == pending.id })
        }

    @Test
    fun `P13 terminal transitions cannot be rewritten`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val taken = requireNotNull(repo.ensureDose(rule, at, zone))
            assertTrue(repo.markTaken(taken.id, at.plusSeconds(1)))

            assertFalse(repo.markTaken(taken.id, at.plusSeconds(2)))
            assertFalse(repo.markSkipped(taken.id, at.plusSeconds(3)))
            assertFalse(
                repo.snooze(
                    taken.id,
                    at.plusSeconds(600),
                    auto = true,
                    expectedAutoSnoozeCount = 0,
                    now = at,
                ),
            )
            repo.refresh()
            assertEquals(
                DoseStatus.TAKEN,
                repo.snapshot.value.doses
                    .single()
                    .status,
            )
            assertEquals(
                at.plusSeconds(1),
                repo.snapshot.value.doses
                    .single()
                    .actedAt,
            )

            val missed = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            assertTrue(repo.markMissed(missed.id, at.plusSeconds(4)))
            assertFalse(repo.snooze(missed.id, at.plusSeconds(600), auto = false, now = at))
            assertTrue(repo.markTaken(missed.id, at.plusSeconds(5))) // taken late
            repo.refresh()
            assertEquals(
                DoseStatus.TAKEN,
                repo.snapshot.value.doses
                    .first { it.id == missed.id }
                    .status,
            )
        }

    @Test
    fun `P14 clearSnooze, pendingDoses and dayRange respect their contracts`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val until = at.plusSeconds(600)

            assertTrue(repo.snooze(dose.id, until, auto = true, expectedAutoSnoozeCount = 0, now = at))
            assertTrue(repo.clearSnooze(dose.id))
            repo.refresh()
            assertNull(
                repo.snapshot.value.doses
                    .single()
                    .snoozedUntil,
            )

            assertEquals(1, repo.pendingDoses().size)
            assertEquals(1, repo.dayRange(dose.localDate, dose.localDate).doses.size)
            assertTrue(
                repo.dayRange(dose.localDate.plusDays(1), dose.localDate.plusDays(2)).doses.isEmpty(),
            )
        }

    @Test
    fun `P14 a range read sees terminal history outside the snapshot and its archived name`() =
        runBlocking {
            val oldDate = at.atZone(zone).toLocalDate().minusDays(60)
            val (pillId, rule) = savePillWithRule(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = oldDate))
            val oldDose =
                requireNotNull(
                    repo.ensureDose(
                        rule,
                        oldDate.atTime(8, 0).atZone(zone).toInstant(),
                        zone,
                    ),
                )
            repo.markTaken(oldDose.id, at)
            repo.deletePill(pillId)
            repo.refresh()
            assertTrue(
                repo.snapshot.value.doses
                    .none { it.id == oldDose.id },
            )

            val range = repo.dayRange(oldDate, oldDate)
            val read = range.doses.single()

            assertEquals(oldDose.id, read.id)
            assertEquals("Aspirin", read.archivedPillName)
            assertTrue(range.pills.none { it.id == pillId })
        }

    @Test
    fun `the snapshot reports loading until a successful read`() =
        runBlocking {
            assertEquals(SnapshotReadState.Loading, repo.readState.value)

            repo.refresh()

            assertEquals(SnapshotReadState.Loaded, repo.readState.value)
        }

    @Test
    fun `P15 ensureDose refreshes a fresh snapshot and returns null for a deleted rule`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))

            val fresh = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())
            val existing = requireNotNull(fresh.ensureDose(rule, at, zone))
            assertEquals(dose.id, existing.id)
            assertEquals(1, fresh.snapshot.value.doses.size)

            repo.savePill(pill().copy(id = pillId), emptyList())
            assertNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
        }

    @Test
    fun `P16 data survives closing and reopening the database`() =
        runBlocking {
            val name = "reopen-${System.nanoTime()}.db"
            val fileDb = Db(context, name)
            try {
                val fileRepo =
                    PillsRepository(fileDb, AppTime.fixed(clock), readScope = testReadScope())
                fileRepo.savePill(pill("Aspirin"), listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))))
                fileRepo.refresh()
                assertEquals(1, fileRepo.snapshot.value.pills.size)
            } finally {
                fileDb.close()
            }

            val reopened = Db(context, name)
            try {
                val reopenedRepo =
                    PillsRepository(reopened, AppTime.fixed(clock), readScope = testReadScope())
                reopenedRepo.refresh()
                assertEquals(1, reopenedRepo.snapshot.value.pills.size)
                assertEquals(
                    "Aspirin",
                    reopenedRepo.snapshot.value.pills
                        .single()
                        .name,
                )
            } finally {
                reopened.close()
                context.deleteDatabase(name)
            }
        }

    @Test
    fun `P17 null optionals round-trip and updates keep the id`() =
        runBlocking {
            val minimal = Pill(name = "Minimal")
            val pillId = repo.savePill(minimal, emptyList())
            repo.refresh()

            val saved =
                repo.snapshot.value.pills
                    .single()
            assertEquals(pillId, saved.id)
            assertNull(saved.strength)
            assertNull(saved.notes)
            assertNull(saved.stockCount)
            assertNull(saved.soundPath)
            assertEquals(RingStyle.FULL_SCREEN, saved.ringStyle)
            assertEquals(1, saved.unitsPerDose)
            assertTrue(saved.active)

            repo.savePill(saved.copy(name = "Renamed", strength = "200 mg"), emptyList())
            repo.refresh()
            assertEquals(1, repo.snapshot.value.pills.size)
            assertEquals(
                pillId,
                repo.snapshot.value.pills
                    .single()
                    .id,
            )
            assertEquals(
                "Renamed",
                repo.snapshot.value.pills
                    .single()
                    .name,
            )
        }

    @Test
    fun `P18 snooze rejects a target that is not in the future`(): Unit =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repo.snooze(dose.id, at, auto = false, now = at) }
            }
        }

    @Test
    fun `P19 concurrent snoozes do not lose increments`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val until = at.plusSeconds(600)

            val results =
                (1..10)
                    .map { index ->
                        async(Dispatchers.Default) {
                            repo.snooze(dose.id, until.plusSeconds(index.toLong()), auto = false, now = at)
                        }
                    }.awaitAll()

            assertTrue(results.all { it })
            repo.refresh()
            val stored =
                repo.snapshot.value.doses
                    .single()
            assertEquals(10, stored.snoozeCount)
            assertEquals(0, stored.autoSnoozeCount)
        }

    @Test
    fun `P20 auto snooze is compare-and-set on the observed count`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val until = at.plusSeconds(600)

            assertTrue(
                repo.snooze(dose.id, until, auto = true, expectedAutoSnoozeCount = 0, now = at),
            )
            assertFalse(
                repo.snooze(
                    dose.id,
                    until.plusSeconds(600),
                    auto = true,
                    expectedAutoSnoozeCount = 0,
                    now = at,
                ),
            )

            repo.refresh()
            val stored =
                repo.snapshot.value.doses
                    .single()
            assertEquals(1, stored.autoSnoozeCount)
            assertEquals(1, stored.snoozeCount)
        }

    @Test
    fun `P21 rescheduleDose preserves status, snooze and counts`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val until = at.plusSeconds(600)
            assertTrue(repo.snooze(dose.id, until, auto = false, now = at))

            val moved = at.plusSeconds(3_600)
            assertTrue(repo.rescheduleDose(dose.id, moved))
            repo.refresh()

            val stored =
                repo.snapshot.value.doses
                    .single()
            assertEquals(moved, stored.scheduledAt)
            assertEquals(until, stored.snoozedUntil)
            assertEquals(1, stored.snoozeCount)
            assertEquals(DoseStatus.PENDING, stored.status)
            assertFalse(repo.rescheduleDose(999_999, moved))
        }

    @Test
    fun `P22 AutoSnooze feeds the repository compare-and-set`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val dose = requireNotNull(repo.ensureDose(rule, at, zone))
            val timeoutAt = at.plusSeconds(600)
            val decision = AlarmPolicy.onTimeout(dose, timeoutAt, AlarmSettings())
            assertTrue(decision is TimeoutDecision.AutoSnooze)
            decision as TimeoutDecision.AutoSnooze

            assertTrue(
                repo.snooze(
                    dose.id,
                    decision.until,
                    auto = true,
                    expectedAutoSnoozeCount = decision.observedAutoSnoozeCount,
                    now = timeoutAt,
                ),
            )
            repo.refresh()

            val stored =
                repo.snapshot.value.doses
                    .single()
            assertEquals(decision.newAutoSnoozeCount, stored.autoSnoozeCount)
            assertEquals(decision.until, stored.snoozedUntil)
        }

    @Test
    fun `P23 a rule cannot be reassigned from another pill`() =
        runBlocking {
            val pillA = repo.savePill(pill("A"), listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))))
            val pillB = repo.savePill(pill("B"), listOf(AlarmRule(defaultTime = LocalTime.of(9, 0))))
            repo.refresh()
            val ruleA =
                repo.snapshot.value.rules
                    .single { it.pillId == pillA }
            val ruleB =
                repo.snapshot.value.rules
                    .single { it.pillId == pillB }

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repo.savePill(
                        pill("A").copy(id = pillA),
                        listOf(ruleB.copy(pillId = pillB)),
                    )
                }
            }
            repo.refresh()

            assertTrue(
                repo.snapshot.value.rules
                    .any { it.id == ruleA.id && it.pillId == pillA },
            )
            assertTrue(
                repo.snapshot.value.rules
                    .any { it.id == ruleB.id && it.pillId == pillB },
            )
        }

    @Test
    fun `P24 duplicate rule ids are rejected`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repo.savePill(pill().copy(id = pillId), listOf(rule, rule))
                }
            }
            repo.refresh()

            assertEquals(1, repo.snapshot.value.rules.size)
            assertEquals(
                rule.id,
                repo.snapshot.value.rules
                    .single()
                    .id,
            )
        }

    @Test
    fun `P28 corrupt rows are skipped and counted`() =
        runBlocking {
            val (pillId, rule) = savePillWithRule()
            requireNotNull(repo.ensureDose(rule, at, zone))

            db.writableDatabase.execSQL("UPDATE pills SET ring_style = 'BOGUS'")
            db.writableDatabase.execSQL("UPDATE alarm_rules SET start_date = 'not-a-date'")

            repo.refresh()
            val snapshot = repo.snapshot.value
            assertTrue(snapshot.pills.isEmpty())
            assertTrue(snapshot.rules.isEmpty())
            assertEquals(1, snapshot.doses.size)
            assertEquals(2, snapshot.corruptRows)
            assertEquals(setOf(rule.id), snapshot.corruptRuleIds)
            assertEquals(setOf(pillId), snapshot.corruptPillIds)
            assertFalse(snapshot.corruptUnattributed)
        }

    @Test
    fun `P28 a corrupt day override is attributed to its rule`() =
        runBlocking {
            val (_, rule) =
                savePillWithRule(
                    AlarmRule(
                        defaultTime = LocalTime.of(8, 0),
                        overrides = mapOf(DayOfWeek.MONDAY to LocalTime.of(9, 0)),
                    ),
                )

            db.writableDatabase.execSQL("PRAGMA ignore_check_constraints = ON")
            db.writableDatabase.execSQL("UPDATE day_overrides SET day_of_week = 9")
            db.writableDatabase.execSQL("PRAGMA ignore_check_constraints = OFF")

            repo.refresh()
            val snapshot = repo.snapshot.value
            assertEquals(1, snapshot.corruptRows)
            assertEquals(setOf(rule.id), snapshot.corruptRuleIds)
            assertTrue(snapshot.corruptPillIds.isEmpty())
            assertFalse(snapshot.corruptUnattributed)
            assertTrue(
                snapshot.rules
                    .single()
                    .overrides
                    .isEmpty(),
            )
        }

    @Test
    fun `P28 a corrupt dose is attributed to its rule`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            requireNotNull(repo.ensureDose(rule, at, zone))

            db.writableDatabase.execSQL("UPDATE doses SET local_date = 'not-a-date'")

            repo.refresh()
            val snapshot = repo.snapshot.value
            assertEquals(1, snapshot.corruptRows)
            assertEquals(setOf(rule.id), snapshot.corruptRuleIds)
            assertTrue(snapshot.doses.isEmpty())
        }

    @Test
    fun `P28 suspectRuleIds scopes cleanup and unattributed corruption fails safe`() {
        val rules =
            listOf(
                AlarmRule(id = 1, pillId = 10),
                AlarmRule(id = 2, pillId = 20),
            )
        val corruptPill = Snapshot(corruptRows = 1, corruptPillIds = setOf(10), rules = rules)
        assertEquals(setOf(1L), corruptPill.suspectRuleIds())

        val corruptRule = Snapshot(corruptRows = 1, corruptRuleIds = setOf(2), rules = rules)
        assertEquals(setOf(2L), corruptRule.suspectRuleIds())

        val unattributed = Snapshot(corruptRows = 1, corruptUnattributed = true, rules = rules)
        assertNull(unattributed.suspectRuleIds())

        assertEquals(emptySet<Long>(), Snapshot().suspectRuleIds())
    }

    @Test
    fun `P29 ensureDoses materializes a batch in one pass`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val requests =
                listOf(
                    EnsureDoseRequest(rule, at),
                    EnsureDoseRequest(rule, at.plusSeconds(86_400)),
                )

            val doses = repo.ensureDoses(requests, zone)

            assertEquals(2, doses.filterNotNull().size)
            assertEquals(2, repo.snapshot.value.doses.size)
        }

    @Test
    fun `P29 ensureDoses rolls back the batch when an insert fails`() =
        runBlocking {
            repo.savePill(
                pill(),
                listOf(
                    AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = at.atZone(zone).toLocalDate()),
                    AlarmRule(defaultTime = LocalTime.of(9, 0)),
                ),
            )
            val rules = repo.snapshot.value.rules
            val first = rules.first { it.defaultTime == LocalTime.of(8, 0) }
            val second = rules.first { it.defaultTime == LocalTime.of(9, 0) }
            db.writableDatabase.execSQL(
                """
                CREATE TRIGGER fail_insert BEFORE INSERT ON doses
                WHEN NEW.rule_id = ${second.id}
                BEGIN SELECT RAISE(ABORT, 'boom'); END
                """.trimIndent(),
            )

            assertThrows(SQLiteException::class.java) {
                runBlocking {
                    repo.ensureDoses(
                        listOf(
                            EnsureDoseRequest(first, at),
                            EnsureDoseRequest(second, at.plusSeconds(86_400 + 3_600)),
                        ),
                        zone,
                    )
                }
            }

            repo.refresh()
            assertTrue(
                repo.snapshot.value.doses
                    .isEmpty(),
            )
        }

    @Test
    fun `P29 applyDosePlan applies stale, rescheduled and missed in one pass`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val stale = requireNotNull(repo.ensureDose(rule, at, zone))
            val moved = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            val missed = requireNotNull(repo.ensureDose(rule, at.plusSeconds(172_800), zone))
            val terminal = requireNotNull(repo.ensureDose(rule, at.plusSeconds(259_200), zone))
            repo.markTaken(terminal.id, at.plusSeconds(1))
            val movedTo = at.plusSeconds(90_000)
            val missedAt = at.plusSeconds(120)

            val outcome =
                repo.applyDosePlan(
                    DosePlan(
                        staleDoseIds = listOf(stale.id, terminal.id),
                        rescheduled = listOf(RescheduleRequest(moved.id, movedTo)),
                        missedDoseIds = listOf(missed.id, terminal.id),
                        missedAt = missedAt,
                    ),
                )

            assertEquals(setOf(stale.id), outcome.deletedDoseIds)
            assertEquals(setOf(moved.id), outcome.rescheduledDoseIds)
            assertEquals(setOf(missed.id), outcome.missedDoseIds)
            val doses =
                repo.snapshot.value.doses
                    .associateBy { it.id }
            assertTrue(stale.id !in doses)
            assertEquals(movedTo, doses.getValue(moved.id).scheduledAt)
            assertEquals(DoseStatus.PENDING, doses.getValue(moved.id).status)
            assertEquals(DoseStatus.MISSED, doses.getValue(missed.id).status)
            assertEquals(missedAt, doses.getValue(missed.id).actedAt)
            assertEquals(DoseStatus.TAKEN, doses.getValue(terminal.id).status)
            assertEquals(3, doses.size)
        }

    @Test
    fun `P29 a failed applyDosePlan leaves no partial writes`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val stale = requireNotNull(repo.ensureDose(rule, at, zone))
            val missed = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            db.writableDatabase.execSQL(
                """
                CREATE TRIGGER fail_miss BEFORE UPDATE OF status ON doses
                WHEN NEW.id = ${missed.id} AND NEW.status = 'MISSED'
                BEGIN SELECT RAISE(ABORT, 'boom'); END
                """.trimIndent(),
            )

            assertThrows(SQLiteException::class.java) {
                runBlocking {
                    repo.applyDosePlan(
                        DosePlan(
                            staleDoseIds = listOf(stale.id),
                            missedDoseIds = listOf(missed.id),
                            missedAt = at.plusSeconds(60),
                        ),
                    )
                }
            }

            repo.refresh()
            val doses =
                repo.snapshot.value.doses
                    .associateBy { it.id }
            assertTrue(stale.id in doses)
            assertEquals(DoseStatus.PENDING, doses.getValue(missed.id).status)
        }

    @Test
    fun `P31 deletePendingDose removes only pending rows`() =
        runBlocking {
            val (_, rule) = savePillWithRule()
            val pending = requireNotNull(repo.ensureDose(rule, at, zone))
            val taken = requireNotNull(repo.ensureDose(rule, at.plusSeconds(86_400), zone))
            repo.markTaken(taken.id, at.plusSeconds(90_000))

            assertTrue(repo.deletePendingDose(pending.id))
            assertFalse(repo.deletePendingDose(taken.id))
            repo.refresh()

            assertEquals(1, repo.snapshot.value.doses.size)
            assertEquals(
                taken.id,
                repo.snapshot.value.doses
                    .single()
                    .id,
            )
        }
}
