package es.ishigooka.iforgor.alarm

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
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
    private lateinit var runtime: AlarmRuntime
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z") // 08:00 Madrid

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null)
        repository = PillsRepository(db)
        notifications = NotificationCenter(context)
        notifications.createChannels()
        ringSession = RingSession()
        runtime =
            AlarmRuntime(
                context = context,
                repository = repository,
                settings = SettingsStore(context),
                scheduler = AlarmScheduler(context),
                notifications = notifications,
                ringSession = ringSession,
                clock = Clock.fixed(now, zone),
                zoneProvider = { zone },
            )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun saveDose(): Pair<Pill, Long> =
        runBlocking {
            val pill = Pill(name = "Aspirin")
            repository.savePill(pill, listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))))
            repository.refresh()
            val snapshot = repository.current()
            val dose =
                requireNotNull(
                    repository.ensureDose(
                        snapshot.rules.single(),
                        now,
                        zone,
                    ),
                )
            snapshot.pills.single() to dose.id
        }

    private fun postedNotification(id: Int) =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)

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
    fun `H6 a rejected ring service still posts the notification fallback`() =
        runBlocking {
            val (_, doseId) = saveDose()

            runtime.onRingServiceUnavailable(listOf(doseId))

            val posted = postedNotification(RingService.NOTIFICATION_ID)
            assertNotNull(posted)
            assertEquals(3, posted.actions.size)
            assertNotNull(posted.deleteIntent)
        }
}
