package es.ishigooka.iforgor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillsRepositoryTest {

    private lateinit var db: Db
    private lateinit var repo: PillsRepository
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val at: Instant = Instant.parse("2026-12-07T07:00:00Z") // 08:00 Madrid

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Db(context, name = null) // in-memory
        repo = PillsRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun pill(name: String = "Aspirin") = Pill(
        name = name,
        strength = "100 mg",
        stockCount = 30,
        ringStyle = RingStyle.NOTIFICATION,
        soundPath = "/sounds/aspirin.mp3",
    )

    private fun savePillWithRule(
        rule: AlarmRule = AlarmRule(defaultTime = LocalTime.of(8, 0)),
    ): Pair<Long, AlarmRule> = runBlocking {
        val pillId = repo.savePill(pill(), listOf(rule))
        repo.refresh()
        pillId to repo.snapshot.value.rules.single()
    }

    @Test
    fun `P1 pill rules and overrides round-trip`() = runBlocking {
        val rule = AlarmRule(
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
    fun `P2 ensureDose is idempotent per rule and local date`() = runBlocking {
        val (_, rule) = savePillWithRule()

        val first = repo.ensureDose(rule, at, zone)
        val second = repo.ensureDose(rule, at, zone)
        repo.refresh()

        assertEquals(first.id, second.id)
        assertEquals(1, repo.snapshot.value.doses.size)
    }

    @Test
    fun `P3 snooze fields round-trip and manual resets auto count`() = runBlocking {
        val (_, rule) = savePillWithRule()
        val dose = repo.ensureDose(rule, at, zone)
        val until = at.plusSeconds(600)

        repo.snooze(dose.id, until, auto = true, now = at)
        repo.refresh()
        var snoozed = repo.snapshot.value.doses.single()
        assertEquals(DoseStatus.PENDING, snoozed.status)
        assertEquals(until, snoozed.snoozedUntil)
        assertEquals(1, snoozed.autoSnoozeCount)
        assertEquals(1, snoozed.snoozeCount)

        repo.snooze(dose.id, until.plusSeconds(600), auto = false, now = until)
        repo.refresh()
        snoozed = repo.snapshot.value.doses.single()
        assertEquals(0, snoozed.autoSnoozeCount)
        assertEquals(2, snoozed.snoozeCount)
    }

    @Test
    fun `P4 removing a rule keeps terminal history and drops pending doses`() = runBlocking {
        val (pillId, rule) = savePillWithRule()
        val dose = repo.ensureDose(rule, at, zone)
        repo.markTaken(dose.id, at.plusSeconds(30))

        repo.savePill(pill().copy(id = pillId), emptyList())
        repo.refresh()

        assertTrue(repo.snapshot.value.rules.isEmpty())
        val kept = repo.snapshot.value.doses.single()
        assertEquals(DoseStatus.TAKEN, kept.status)
    }

    @Test
    fun `P5 savePill rolls back when a rule update fails`() = runBlocking {
        val valid = AlarmRule(defaultTime = LocalTime.of(8, 0))
        val missing = AlarmRule(id = 999_999L, defaultTime = LocalTime.of(9, 0))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.savePill(pill(), listOf(valid, missing)) }
        }
        repo.refresh()

        assertTrue(repo.snapshot.value.pills.isEmpty())
        assertTrue(repo.snapshot.value.rules.isEmpty())
    }

    @Test
    fun `P7 changing a rule time drops its pending doses only`() = runBlocking {
        val (pillId, rule) = savePillWithRule()
        val taken = repo.ensureDose(rule, at, zone)
        repo.markTaken(taken.id, at.plusSeconds(30))
        val pending = repo.ensureDose(rule, at.plusSeconds(86_400), zone)

        repo.savePill(
            pill().copy(id = pillId),
            listOf(rule.copy(defaultTime = LocalTime.of(9, 0))),
        )
        repo.refresh()

        val doses = repo.snapshot.value.doses
        assertEquals(1, doses.size)
        assertEquals(DoseStatus.TAKEN, doses.single().status)
        assertEquals(taken.id, doses.single().id)
        assertEquals(LocalTime.of(9, 0), repo.snapshot.value.rules.single().defaultTime)
        assertTrue(doses.none { it.id == pending.id })
    }

    @Test
    fun `P8 deleting a pill drops pending doses and cascades rules`() = runBlocking {
        val (pillId, rule) = savePillWithRule()
        val pending = repo.ensureDose(rule, at, zone)
        val taken = repo.ensureDose(rule, at.plusSeconds(86_400), zone)
        repo.markTaken(taken.id, at.plusSeconds(90_000))

        repo.deletePill(pillId)
        repo.refresh()

        val snapshot = repo.snapshot.value
        assertTrue(snapshot.pills.isEmpty())
        assertTrue(snapshot.rules.isEmpty())
        assertEquals(1, snapshot.doses.size)
        assertEquals(taken.id, snapshot.doses.single().id)
        assertTrue(snapshot.doses.none { it.id == pending.id })
    }


    @Test
    fun `P11 SQL metacharacters in user text are stored as data`() = runBlocking {
        val name = "St. John's wort'; DROP TABLE pills;--"
        val pillId = repo.savePill(pill(name), emptyList())
        repo.refresh()

        assertEquals(1, repo.snapshot.value.pills.size)
        assertEquals(name, repo.snapshot.value.pills.single().name)
        assertEquals(pillId, repo.snapshot.value.pills.single().id)

        // The table is still there and usable after the attempted injection.
        repo.savePill(pill("Ibuprofen"), emptyList())
        repo.refresh()
        assertEquals(2, repo.snapshot.value.pills.size)
    }
}
