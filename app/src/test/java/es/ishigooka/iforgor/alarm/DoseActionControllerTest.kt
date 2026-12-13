package es.ishigooka.iforgor.alarm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DoseActionControllerTest {
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private lateinit var controller: DoseActionController
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null)
        repository = PillsRepository(db)
        val runtime =
            AlarmRuntime(
                context = context,
                repository = repository,
                settings = SettingsStore(context),
                scheduler = AlarmScheduler(context, Clock.fixed(now, zone), { zone }),
                notifications = NotificationCenter(context).also { it.createChannels() },
                ringSession = RingSession(),
                clock = Clock.fixed(now, zone),
                zoneProvider = { zone },
            )
        controller =
            DoseActionController(
                runtime,
                CoroutineScope(Dispatchers.IO),
            )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun saveDose(): Long =
        runBlocking {
            val pill = Pill(name = "Aspirin")
            val pillId = repository.savePill(pill, listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))))
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            requireNotNull(repository.ensureDose(rule, now, zone)).id
        }

    private fun awaitOutcome(): DoseActionState =
        runBlocking {
            withTimeout(5_000) {
                controller.state.first { it !is DoseActionState.Running && it !is DoseActionState.Idle }
            }
        }

    @Test
    fun `taking a due dose applies and updates the row`() {
        val doseId = saveDose()

        controller.take(doseId)

        assertEquals(DoseActionState.Applied, awaitOutcome())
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
    fun `snoozing a due dose applies`() {
        val doseId = saveDose()

        controller.snooze(doseId)

        assertEquals(DoseActionState.Applied, awaitOutcome())
        assertNotNull(
            repository
                .current()
                .doses
                .single { it.id == doseId }
                .snoozedUntil,
        )
    }

    @Test
    fun `a terminal dose is rejected`() {
        val doseId = saveDose()
        controller.take(doseId)
        assertEquals(DoseActionState.Applied, awaitOutcome())
        controller.consume()

        controller.take(doseId)

        assertEquals(DoseActionState.Rejected, awaitOutcome())
    }

    @Test
    fun `consume drops an applied outcome`() {
        val doseId = saveDose()
        controller.take(doseId)
        assertEquals(DoseActionState.Applied, awaitOutcome())

        controller.consume()

        assertEquals(DoseActionState.Idle, controller.state.value)
    }
}
