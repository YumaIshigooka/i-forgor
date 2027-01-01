package es.ishigooka.iforgor.alarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class NotificationLifetimeTest {
    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var notifications: NotificationCenter
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null)
        repository = PillsRepository(db, AppTime.fixed(Clock.fixed(now, zone)), readScope = testReadScope())
        notifications = NotificationCenter(context)
        notifications.createChannels()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun activeNotifications(): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private suspend fun saveMissed(
        name: String = "Aspirin",
        at: Instant = now,
    ): Pair<Pill, Dose> {
        val local = at.atZone(zone)
        val pillId =
            repository.savePill(
                Pill(name = name),
                listOf(AlarmRule(defaultTime = local.toLocalTime(), startDate = local.toLocalDate())),
            )
        repository.refresh()
        val pill = repository.current().pills.single { it.id == pillId }
        val rule = repository.current().rules.single { it.pillId == pillId }
        val dose = requireNotNull(repository.ensureDose(rule, at, zone))
        repository.markMissed(dose.id, at.plusSeconds(60))
        repository.refresh()
        return pill to dose
    }

    @Test
    fun `a missed notification stays while its row is still missed`() =
        runBlocking {
            val (pill, dose) = saveMissed()
            notifications.showMissed(dose, pill)

            NotificationLifetime(notifications, repository).pruneMissed()

            assertEquals(2, activeNotifications().size)
        }

    @Test
    fun `a missed notification is removed with its deleted history row`() =
        runBlocking {
            val (pill, dose) = saveMissed()
            notifications.showMissed(dose, pill)
            repository.deletePill(pill.id, deleteHistory = true)

            NotificationLifetime(notifications, repository).pruneMissed()

            assertTrue(activeNotifications().isEmpty())
        }

    @Test
    fun `a notification for a no-longer-missed row is removed`() =
        runBlocking {
            val (pill, dose) = saveMissed()
            notifications.showMissed(dose, pill)
            repository.markTaken(dose.id, now.plusSeconds(120))

            NotificationLifetime(notifications, repository).pruneMissed()

            assertTrue(activeNotifications().isEmpty())
        }

    @Test
    fun `P13 an aged-out missed row keeps its notification`() =
        runBlocking {
            val old = now.minusSeconds(60L * 24 * 60 * 60)
            val (pill, dose) = saveMissed(at = old)
            assertTrue(repository.current().doses.none { it.id == dose.id })
            notifications.showMissed(dose, pill)

            NotificationLifetime(notifications, repository).pruneMissed()

            assertEquals(2, activeNotifications().size)
        }
}
