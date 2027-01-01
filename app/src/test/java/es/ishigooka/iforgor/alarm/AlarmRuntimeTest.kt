package es.ishigooka.iforgor.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AlarmRuntimeTest {
    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var notifications: NotificationCenter
    private lateinit var ringSession: RingSession
    private lateinit var settingsStore: SettingsStore
    private lateinit var runtime: AlarmRuntime
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z") // 08:00 Madrid
    private val time: AppTime = AppTime.fixed(Clock.fixed(now, zone))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null)
        repository = PillsRepository(db, time, readScope = testReadScope())
        notifications = NotificationCenter(context)
        notifications.createChannels()
        ringSession = RingSession()
        settingsStore = SettingsStore(context)
        runtime =
            AlarmRuntime(
                context = context,
                repository = repository,
                settings = settingsStore,
                scheduler = AlarmScheduler(context, time),
                notifications = notifications,
                ringSession = ringSession,
                time = time,
            )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun scheduledRuleAlarm(ruleId: Long): Long? =
        shadowOf(context.getSystemService(AlarmManager::class.java))
            .scheduledAlarms
            .firstOrNull { alarm ->
                val intent = shadowOf(alarm.operation).savedIntent
                intent.action == AlarmReceiver.ACTION_ALARM &&
                    intent.getLongExtra(AlarmReceiver.EXTRA_RULE_ID, -1L) == ruleId
            }?.triggerAtTime

    private fun saveDose(): Pair<Pill, Long> {
        val (pill, _, doseId) = saveNamedDose("Aspirin")
        return pill to doseId
    }

    private fun saveNamedDose(
        name: String,
        startDate: LocalDate = LocalDate.of(2026, 12, 7),
    ): Triple<Pill, AlarmRule, Long> =
        runBlocking {
            val pill = Pill(name = name)
            val pillId =
                repository.savePill(
                    pill,
                    listOf(
                        AlarmRule(
                            defaultTime = LocalTime.of(8, 0),
                            startDate = startDate,
                        ),
                    ),
                )
            repository.refresh()
            val snapshot = repository.current()
            val savedPill = snapshot.pills.single { it.id == pillId }
            val rule = snapshot.rules.single { it.pillId == pillId }
            val dose =
                requireNotNull(
                    repository.ensureDose(
                        rule,
                        now,
                        zone,
                    ),
                )
            Triple(savedPill, rule, dose.id)
        }

    private fun postedNotification(id: Int) =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)

    @Test
    fun `an action on a projected occurrence materializes it`() =
        runBlocking {
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(9, 0))),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            val scheduledAt = Instant.parse("2026-12-07T08:00:00Z")
            assertTrue(repository.current().doses.isEmpty())

            val applied =
                runtime.onScheduledAction(
                    action = UserAction.TAKEN,
                    ruleId = rule.id,
                    scheduledAt = scheduledAt,
                )

            assertEquals(1, applied)
            val dose = repository.current().doses.single()
            assertEquals(DoseStatus.TAKEN, dose.status)
            assertEquals(scheduledAt, dose.scheduledAt)
        }

    @Test
    fun `a runtime action on an aged missed dose advances generation while the snapshot stays equal`() =
        runBlocking {
            val oldDate = now.atZone(zone).toLocalDate().minusDays(60)
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = oldDate)),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            val oldDose =
                requireNotNull(
                    repository.ensureDose(
                        rule,
                        oldDate.atTime(8, 0).atZone(zone).toInstant(),
                        zone,
                    ),
                )
            repository.markMissed(oldDose.id, now)
            repository.refresh()
            assertTrue(repository.current().doses.none { it.id == oldDose.id })

            val beforeSnapshot = repository.current()
            val beforeGeneration = repository.generation.value

            val applied = runtime.onAction(UserAction.TAKEN, longArrayOf(oldDose.id))

            assertEquals(1, applied)
            assertEquals(beforeSnapshot, repository.current())
            assertTrue(repository.generation.value > beforeGeneration)
            assertEquals(
                DoseStatus.TAKEN,
                repository
                    .dayRange(oldDate, oldDate)
                    .doses
                    .single()
                    .status,
            )
        }

    @Test
    fun `an early action does not rearm the occurrence it resolved`() =
        runBlocking {
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(AlarmRule(defaultTime = LocalTime.of(12, 0))),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            val at = Instant.parse("2026-12-07T11:00:00Z")

            val applied = runtime.onScheduledAction(UserAction.TAKEN, rule.id, at)

            assertEquals(1, applied)
            assertEquals(
                Instant.parse("2026-12-08T11:00:00Z").toEpochMilli(),
                scheduledRuleAlarm(rule.id),
            )
        }

    @Test
    fun `a future terminal row does not suppress the current missed dose on boot`() =
        runBlocking {
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(
                        AlarmRule(
                            defaultTime = LocalTime.of(6, 0),
                            startDate = LocalDate.of(2026, 12, 7),
                        ),
                    ),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            val tomorrow = Instant.parse("2026-12-08T05:00:00Z")
            assertEquals(1, runtime.onScheduledAction(UserAction.TAKEN, rule.id, tomorrow))

            runtime.onBoot(allowService = false)

            val doses = repository.current().doses
            val today = doses.single { it.localDate == LocalDate.of(2026, 12, 7) }
            assertEquals(DoseStatus.MISSED, today.status)
            assertTrue(doses.any { it.localDate == LocalDate.of(2026, 12, 8) })
        }

    @Test
    fun `a future terminal row does not suppress the current alarm`() =
        runBlocking {
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin"),
                    listOf(
                        AlarmRule(
                            defaultTime = LocalTime.of(6, 0),
                            startDate = LocalDate.of(2026, 12, 7),
                        ),
                    ),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            val tomorrow = Instant.parse("2026-12-08T05:00:00Z")
            assertEquals(1, runtime.onScheduledAction(UserAction.TAKEN, rule.id, tomorrow))

            runtime.onAlarm(rule.id, Instant.parse("2026-12-07T05:00:00Z"))

            val doses = repository.current().doses
            assertTrue(doses.any { it.localDate == LocalDate.of(2026, 12, 7) })
            assertTrue(doses.any { it.localDate == LocalDate.of(2026, 12, 8) })
        }

    @Test
    fun `a rule starting tomorrow does not catch up yesterday`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(
                    AlarmRule(
                        defaultTime = LocalTime.of(6, 0),
                        startDate = LocalDate.of(2026, 12, 8),
                    ),
                ),
            )
            repository.refresh()
            assertTrue(repository.current().doses.isEmpty())

            runtime.onBoot(allowService = false)

            assertTrue(repository.current().doses.isEmpty())
        }

    @Test
    fun `R10 a time change does not cancel the notification of a live ring`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
            notifications.showRingFallback(listOf(dose), mapOf(pill.id to pill), snoozeMinutes = 10)
            ringSession.begin(listOf(doseId), now.plusSeconds(900))

            // The rule is disabled behind the ring's back, so this pass plans no
            // ring and used to cancel id 42 while the service still played.
            db.writableDatabase.execSQL("UPDATE alarm_rules SET enabled = 0")
            runtime.onBoot(allowService = false)

            assertNotNull(postedNotification(RingService.NOTIFICATION_ID))
        }

    @Test
    fun `deleting a ringing pill's history stops the live ring`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            liveRing(pill, doseId)

            repository.deletePill(pill.id, deleteHistory = true)
            runtime.onScheduleChanged()

            assertNull(postedNotification(RingService.NOTIFICATION_ID))
            assertNull(ringSession.active())
        }

    @Test
    fun `R5 updating settings persists them and reconciles`() =
        runBlocking {
            val updated =
                AlarmSettings(
                    graceMinutes = 5,
                    ringTimeoutSeconds = 600,
                    defaultSnoozeMinutes = 5,
                    autoSnoozeBaseMinutes = 5,
                    autoSnoozeMax = 2,
                )

            val outcome = runtime.updateSettings(updated)

            assertEquals(SettingsOutcome.Saved, outcome)
            assertEquals(updated, settingsStore.settings.value)
        }

    @Test
    fun `B2 onSnoozeUntil sleeps until the chosen target`() =
        runBlocking {
            val (_, doseId) = saveDose()
            val until = now.plusSeconds(15 * 60)

            val outcome = runtime.onSnoozeUntil(longArrayOf(doseId), until)

            assertTrue(outcome.applied)
            val dose = repository.current().doses.single { it.id == doseId }
            assertEquals(DoseStatus.PENDING, dose.status)
            assertEquals(until, dose.snoozedUntil)
            assertEquals(1, dose.snoozeCount)
            assertEquals(0, dose.autoSnoozeCount)
        }

    @Test
    fun `B3 onSnoozeUntil ignores a target that is not in the future`() =
        runBlocking {
            val (_, doseId) = saveDose()

            val outcome = runtime.onSnoozeUntil(longArrayOf(doseId), now)

            assertFalse(outcome.applied)
            val dose = repository.current().doses.single { it.id == doseId }
            assertEquals(DoseStatus.PENDING, dose.status)
            assertEquals(null, dose.snoozedUntil)
        }

    @Test
    fun `B3 onSnoozeUntil ignores a target before the dose is due`() =
        runBlocking {
            val (_, rule, _) = saveNamedDose("Aspirin")
            val futureDose =
                requireNotNull(
                    repository.ensureDose(rule, now.plusSeconds(24 * 60 * 60), zone),
                )

            runtime.onSnoozeUntil(longArrayOf(futureDose.id), now.plusSeconds(25 * 60 * 60))

            val dose = repository.current().doses.single { it.id == futureDose.id }
            assertEquals(DoseStatus.PENDING, dose.status)
            assertEquals(null, dose.snoozedUntil)
        }

    @Test
    fun `B3 a rejected snooze leaves the live ring and its notification up`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
            notifications.showRingFallback(listOf(dose), mapOf(pill.id to pill), snoozeMinutes = 10)
            ringSession.begin(listOf(doseId), now.plusSeconds(900))

            val outcome = runtime.onSnoozeUntil(longArrayOf(doseId), now.minusSeconds(60))

            assertFalse(outcome.applied)
            assertNotNull(postedNotification(RingService.NOTIFICATION_ID))
            assertNotNull(ringSession.active())
        }

    @Test
    fun `R2 acting on the ringing dose stops the ring from any entry point`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            liveRing(pill, doseId)

            runtime.onAction(UserAction.TAKEN, longArrayOf(doseId))

            assertNull(postedNotification(RingService.NOTIFICATION_ID))
            assertEquals(
                DoseStatus.TAKEN,
                repository
                    .current()
                    .doses
                    .single { it.id == doseId }
                    .status,
            )
        }

    @Test
    fun `acting on an unrelated due dose leaves the live ring up`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            val (_, _, otherDoseId) = saveNamedDose("Other")
            liveRing(pill, doseId)

            runtime.onAction(UserAction.TAKEN, longArrayOf(otherDoseId))

            assertNotNull(postedNotification(RingService.NOTIFICATION_ID))
        }

    @Test
    fun `snoozing an unrelated due dose leaves the live ring up`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            val (_, _, otherDoseId) = saveNamedDose("Other")
            liveRing(pill, doseId)

            runtime.onSnooze(longArrayOf(otherDoseId))

            assertNotNull(postedNotification(RingService.NOTIFICATION_ID))
        }

    @Test
    fun `snoozing the ringing dose stops the ring`() =
        runBlocking {
            val (pill, doseId) = saveDose()
            liveRing(pill, doseId)

            runtime.onSnooze(longArrayOf(doseId))

            assertNull(postedNotification(RingService.NOTIFICATION_ID))
        }

    private fun liveRing(
        pill: Pill,
        doseId: Long,
    ) {
        val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
        notifications.showRingFallback(listOf(dose), mapOf(pill.id to pill), snoozeMinutes = 10)
        ringSession.begin(listOf(doseId), now.plusSeconds(900))
    }

    @Test
    fun `P13 an aged-out missed dose can still be taken late from its notification`() =
        runBlocking {
            val oldDate = now.atZone(zone).toLocalDate().minusDays(60)
            val (pill, rule, _) = saveNamedDose("Aspirin", startDate = oldDate)
            val oldDose =
                requireNotNull(
                    repository.ensureDose(
                        rule,
                        oldDate.atTime(8, 0).atZone(zone).toInstant(),
                        zone,
                    ),
                )
            db.writableDatabase.execSQL(
                "UPDATE doses SET status = ?, acted_at = ? WHERE id = ?",
                arrayOf<Any>(DoseStatus.MISSED.name, now.toEpochMilli(), oldDose.id),
            )
            repository.refresh()
            assertTrue(repository.current().doses.none { it.id == oldDose.id })
            notifications.showMissed(oldDose, pill)
            val manager = context.getSystemService(NotificationManager::class.java)
            assertEquals(2, shadowOf(manager).allNotifications.size)

            val applied = runtime.onAction(UserAction.TAKEN, longArrayOf(oldDose.id))

            assertEquals(1, applied)
            assertEquals(
                DoseStatus.TAKEN,
                repository.dose(oldDose.id)?.status,
            )
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `ScheduleEditor deleting history clears the missed notification`() =
        runBlocking {
            val (pill, _, doseId) = saveNamedDose("Aspirin")
            db.writableDatabase.execSQL(
                "UPDATE doses SET status = ?, acted_at = ? WHERE id = ?",
                arrayOf<Any>(DoseStatus.MISSED.name, now.toEpochMilli(), doseId),
            )
            repository.refresh()
            val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
            notifications.showMissed(dose, pill)
            val manager = context.getSystemService(NotificationManager::class.java)
            assertEquals(2, shadowOf(manager).allNotifications.size)

            val outcome =
                ScheduleEditor(repository, runtime).deletePill(pill.id, deleteHistory = true)

            assertTrue(outcome is WriteOutcome.Saved)
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `a stale missed notification is cleared on boot after a committed delete`() =
        runBlocking {
            val (pill, _, doseId) = saveNamedDose("Aspirin")
            db.writableDatabase.execSQL(
                "UPDATE doses SET status = ?, acted_at = ? WHERE id = ?",
                arrayOf<Any>(DoseStatus.MISSED.name, now.toEpochMilli(), doseId),
            )
            repository.refresh()
            val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
            notifications.showMissed(dose, pill)
            val manager = context.getSystemService(NotificationManager::class.java)
            repository.deletePill(pill.id, deleteHistory = true)
            assertEquals(2, shadowOf(manager).allNotifications.size)

            runtime.onBoot(allowService = false)

            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `a later reconcile clears a stale missed notification`() =
        runBlocking {
            val (pill, _, doseId) = saveNamedDose("Aspirin")
            db.writableDatabase.execSQL(
                "UPDATE doses SET status = ?, acted_at = ? WHERE id = ?",
                arrayOf<Any>(DoseStatus.MISSED.name, now.toEpochMilli(), doseId),
            )
            repository.refresh()
            val dose = requireNotNull(repository.current().doses.firstOrNull { it.id == doseId })
            notifications.showMissed(dose, pill)
            val manager = context.getSystemService(NotificationManager::class.java)
            repository.deletePill(pill.id, deleteHistory = true)
            assertEquals(2, shadowOf(manager).allNotifications.size)

            runtime.onScheduleChanged()

            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }

    @Test
    fun `H6 a rejected ring service still posts the notification fallback`() =
        runBlocking {
            val (_, doseId) = saveDose()

            runtime.onRingServiceUnavailable(listOf(doseId))

            val posted = postedNotification(RingService.NOTIFICATION_ID)
            assertNotNull(posted)
            assertEquals(3, posted.actions.size)
            assertNotNull(posted.deleteIntent)
        }

    @Test
    fun `P28 corrupt rule scope still cleans stale doses of unrelated rules`() =
        runBlocking {
            val (_, ruleA, doseA) = saveNamedDose("A")
            val (_, _, doseB) = saveNamedDose("B")
            db.writableDatabase.execSQL("PRAGMA ignore_check_constraints = ON")
            db.writableDatabase.execSQL(
                "INSERT INTO day_overrides (rule_id, day_of_week, minutes) VALUES (${ruleA.id}, 9, 480)",
            )
            db.writableDatabase.execSQL("PRAGMA ignore_check_constraints = OFF")
            db.writableDatabase.execSQL("UPDATE alarm_rules SET enabled = 0")

            runtime.onBoot(allowService = false)

            val pending = repository.current().doses.filter { it.status == DoseStatus.PENDING }
            assertTrue(pending.any { it.id == doseA })
            assertTrue(pending.none { it.id == doseB })
            assertEquals(setOf(ruleA.id), repository.current().corruptRuleIds)
            assertEquals(1, repository.current().corruptRows)
        }

    private class ZoneChangeFixture(
        val db: Db,
        val repository: PillsRepository,
        val runtime: AlarmRuntime,
        val existingDoseId: Long,
        val ruleId: Long,
    )

    private fun timezoneFixture(
        madrid: ZoneId,
        newYork: ZoneId,
        now: Instant,
        markTaken: Boolean = false,
        boot: Boolean = true,
    ): ZoneChangeFixture =
        runBlocking {
            val localDb = Db(context, name = null)
            var currentZone = madrid
            val localTime = AppTime(nowProvider = { now }, zoneProvider = { currentZone })
            val localRepository = PillsRepository(localDb, localTime, readScope = testReadScope())
            val localRuntime =
                AlarmRuntime(
                    context = context,
                    repository = localRepository,
                    settings = settingsStore,
                    scheduler = AlarmScheduler(context, localTime),
                    notifications = notifications,
                    ringSession = ringSession,
                    time = localTime,
                )
            val pillId =
                localRepository.savePill(
                    Pill(name = "Midnight"),
                    listOf(
                        AlarmRule(
                            defaultTime = LocalTime.MIDNIGHT,
                            startDate = LocalDate.of(2026, 12, 18),
                        ),
                    ),
                )
            localRepository.refresh()
            val rule = localRepository.current().rules.single { it.pillId == pillId }
            val existing =
                requireNotNull(
                    localRepository.ensureDose(
                        rule,
                        Instant.parse("2026-12-18T23:00:00Z"),
                        madrid,
                    ),
                )
            if (markTaken) {
                localRepository.markTaken(existing.id, now)
            }
            currentZone = newYork
            if (boot) {
                localRuntime.onBoot(allowService = false)
            }
            ZoneChangeFixture(localDb, localRepository, localRuntime, existing.id, rule.id)
        }

    @Test
    fun `G3 timezone catch-up across a local-date boundary keeps one ringing dose`() =
        runBlocking {
            val fixture =
                timezoneFixture(
                    madrid = ZoneId.of("Europe/Madrid"),
                    newYork = ZoneId.of("America/New_York"),
                    now = Instant.parse("2026-12-18T23:05:00Z"),
                )
            try {
                val afterBoot = fixture.repository.current().doses
                assertEquals(listOf(fixture.existingDoseId), afterBoot.map { it.id })
                val kept = afterBoot.single()
                assertEquals(DoseStatus.PENDING, kept.status)
                assertEquals(LocalDate.of(2026, 12, 19), kept.localDate)
                assertEquals(Instant.parse("2026-12-18T23:00:00Z"), kept.scheduledAt)

                val applied =
                    fixture.runtime.onAction(
                        UserAction.TAKEN,
                        longArrayOf(fixture.existingDoseId),
                    )

                assertEquals(1, applied)
                val afterTaken = fixture.repository.current().doses
                assertEquals(listOf(fixture.existingDoseId), afterTaken.map { it.id })
                assertEquals(DoseStatus.TAKEN, afterTaken.single().status)
            } finally {
                fixture.db.close()
            }
        }

    @Test
    fun `G3 timezone catch-up does not backfill before an existing terminal dose`() =
        runBlocking {
            val fixture =
                timezoneFixture(
                    madrid = ZoneId.of("Europe/Madrid"),
                    newYork = ZoneId.of("America/New_York"),
                    now = Instant.parse("2026-12-18T23:05:00Z"),
                    markTaken = true,
                )
            try {
                val doses = fixture.repository.current().doses
                assertEquals(listOf(fixture.existingDoseId), doses.map { it.id })
                assertEquals(DoseStatus.TAKEN, doses.single().status)
            } finally {
                fixture.db.close()
            }
        }

    @Test
    fun `G3 an alarm for an older local date does not recreate a dose behind an existing row`() =
        runBlocking {
            val fixture =
                timezoneFixture(
                    madrid = ZoneId.of("Europe/Madrid"),
                    newYork = ZoneId.of("America/New_York"),
                    now = Instant.parse("2026-12-18T05:05:00Z"),
                    boot = false,
                )
            try {
                fixture.runtime.onAlarm(
                    fixture.ruleId,
                    Instant.parse("2026-12-18T05:00:00Z"),
                )

                val doses = fixture.repository.current().doses
                assertEquals(listOf(fixture.existingDoseId), doses.map { it.id })
                assertEquals(DoseStatus.PENDING, doses.single().status)
            } finally {
                fixture.db.close()
            }
        }
}
