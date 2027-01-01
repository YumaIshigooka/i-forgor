package es.ishigooka.iforgor.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.backup.BackupImportOutcome
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.data.BackupDatabase
import es.ishigooka.iforgor.data.BackupPill
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class BackupImportRuntimeTest {
    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var settingsStore: SettingsStore
    private lateinit var notifications: NotificationCenter
    private lateinit var runtime: AlarmRuntime
    private lateinit var alarmManager: AlarmManager
    private lateinit var notificationManager: NotificationManager
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z")
    private val time: AppTime = AppTime.fixed(Clock.fixed(now, zone))

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null)
        repository = PillsRepository(db, time, readScope = testReadScope())
        settingsStore = SettingsStore(context)
        notifications = NotificationCenter(context)
        notifications.createChannels()
        alarmManager = context.getSystemService(AlarmManager::class.java)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        runtime =
            AlarmRuntime(
                context = context,
                repository = repository,
                settings = settingsStore,
                scheduler = AlarmScheduler(context, time),
                notifications = notifications,
                ringSession = RingSession(),
                time = time,
            )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun database(
        pillId: Long,
        ruleId: Long,
        name: String,
    ): BackupDatabase =
        BackupDatabase(
            pills = listOf(BackupPill(Pill(id = pillId, name = name), Instant.parse("2026-11-01T09:30:00Z"))),
            rules = listOf(AlarmRule(id = ruleId, pillId = pillId, defaultTime = LocalTime.of(8, 0))),
        )

    private fun scheduledRuleRequestCodes(): List<Int> =
        shadowOf(alarmManager).scheduledAlarms.map { shadowOf(it.operation).requestCode }

    private fun ringTimeoutCount(): Int =
        shadowOf(alarmManager).scheduledAlarms.count {
            shadowOf(it.operation).savedIntent.action == AlarmReceiver.ACTION_RING_TIMEOUT
        }

    @Test
    fun `P41 import replaces data and settings and re-arms the imported rules`() =
        runBlocking {
            val oldSettings = AlarmSettings(graceMinutes = 30)
            settingsStore.update(oldSettings)
            repository.replaceBackup(database(pillId = 1, ruleId = 2, name = "Old"))
            runtime.onScheduleChanged()
            assertTrue(2 in scheduledRuleRequestCodes())
            notifications.showMissed(
                Dose(
                    id = 900,
                    ruleId = 2,
                    pillId = 1,
                    localDate = LocalDate.of(2026, 12, 7),
                    scheduledAt = now,
                    status = DoseStatus.MISSED,
                    actedAt = now,
                ),
                Pill(id = 1, name = "Old"),
            )
            assertEquals(2, shadowOf(notificationManager).size())

            val newSettings =
                AlarmSettings(
                    graceMinutes = 5,
                    ringTimeoutSeconds = 600,
                    defaultSnoozeMinutes = 15,
                    autoSnoozeBaseMinutes = 20,
                    autoSnoozeMax = 2,
                )
            val imported =
                BackupData(
                    database = database(pillId = 7, ruleId = 3, name = "Imported"),
                    settings = newSettings,
                )

            val outcome = runtime.importBackup(imported)

            assertEquals(BackupImportOutcome.Imported, outcome)
            assertEquals(newSettings, settingsStore.settings.value)
            assertEquals(newSettings, SettingsStore(context).settings.value)
            assertEquals(listOf(7L), repository.current().pills.map { it.id })
            assertEquals(listOf(3L), repository.current().rules.map { it.id })
            val requestCodes = scheduledRuleRequestCodes()
            assertTrue(3 in requestCodes)
            assertTrue(2 !in requestCodes)
            assertEquals(0, shadowOf(notificationManager).size())
        }

    @Test
    fun `P38 a failed import leaves the old data and settings intact`() =
        runBlocking {
            val oldSettings = AlarmSettings(graceMinutes = 30)
            val oldDatabase = database(pillId = 1, ruleId = 2, name = "Old")
            settingsStore.update(oldSettings)
            repository.replaceBackup(oldDatabase)
            db.writableDatabase.execSQL(
                "CREATE TRIGGER fail_import BEFORE INSERT ON pills " +
                    "BEGIN SELECT RAISE(ABORT, 'interrupted'); END",
            )
            val imported =
                BackupData(
                    database = database(pillId = 7, ruleId = 3, name = "Imported"),
                    settings = AlarmSettings(graceMinutes = 5),
                )

            val outcome = runtime.importBackup(imported)

            assertEquals(BackupImportOutcome.Failed(settingsRestored = true), outcome)
            assertEquals(oldSettings, settingsStore.settings.value)
            val read = repository.readBackup()
            assertEquals(oldDatabase, read.database)
            assertEquals(0, read.skippedRows)
            assertEquals(listOf(1L), repository.current().pills.map { it.id })
        }

    @Test
    fun `P47 a cancelled caller cannot split the import`() =
        runBlocking {
            val oldDatabase = database(pillId = 1, ruleId = 2, name = "Old")
            settingsStore.update(AlarmSettings(graceMinutes = 30))
            repository.replaceBackup(oldDatabase)
            val newSettings = AlarmSettings(graceMinutes = 5)
            val imported =
                BackupData(
                    database = database(pillId = 7, ruleId = 3, name = "Imported"),
                    settings = newSettings,
                )

            val job =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    runtime.importBackup(imported)
                }
            job.cancel()
            job.join()

            assertEquals(newSettings, settingsStore.settings.value)
            assertEquals(imported.database, repository.readBackup().database)
            assertEquals(listOf(7L), repository.current().pills.map { it.id })
        }

    @Test
    fun `P48 import cancels the previous fallback ring timeout`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Old"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = now.atZone(zone).toLocalDate())),
            )
            repository.refresh()
            val rule = repository.current().rules.single()
            val dose = requireNotNull(repository.ensureDose(rule, now, zone))
            runtime.onRingServiceUnavailable(listOf(dose.id))
            assertEquals(1, ringTimeoutCount())

            val outcome =
                runtime.importBackup(
                    BackupData(
                        database = database(pillId = 7, ruleId = 3, name = "Imported"),
                    ),
                )

            assertEquals(BackupImportOutcome.Imported, outcome)
            assertEquals(0, ringTimeoutCount())
        }
}
