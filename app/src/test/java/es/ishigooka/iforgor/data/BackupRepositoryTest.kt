package es.ishigooka.iforgor.data

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import es.ishigooka.iforgor.testReadScope
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class BackupRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: Db
    private lateinit var repository: PillsRepository
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z")
    private val clock: Clock = Clock.fixed(now, zone)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Db(context, name = null)
        repository = PillsRepository(db, AppTime.fixed(clock), readScope = testReadScope())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun backup(
        pillId: Long = 7,
        name: String = "Backup pill",
        ruleId: Long = 3,
        doseId: Long = 100,
    ): BackupDatabase {
        val pill =
            Pill(
                id = pillId,
                name = name,
                strength = "500 mg",
                notes = "notes",
                colorArgb = 0xFF336699.toInt(),
                stockCount = 30,
                unitsPerDose = 2,
                ringStyle = RingStyle.FULL_SCREEN,
                active = false,
            )
        val rule =
            AlarmRule(
                id = ruleId,
                pillId = pillId,
                defaultTime = LocalTime.of(20, 45),
                overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(10, 30)),
                enabled = true,
                startDate = LocalDate.of(2026, 12, 1),
                endDate = LocalDate.of(2027, 1, 31),
            )
        val doses =
            listOf(
                Dose(
                    id = doseId,
                    ruleId = ruleId,
                    pillId = pillId,
                    localDate = LocalDate.of(2026, 12, 7),
                    scheduledAt = Instant.parse("2026-12-07T19:45:00Z"),
                    status = DoseStatus.PENDING,
                    snoozedUntil = Instant.parse("2026-12-07T19:55:00Z"),
                    autoSnoozeCount = 2,
                    snoozeCount = 3,
                ),
                Dose(
                    id = doseId + 1,
                    ruleId = ruleId,
                    pillId = pillId,
                    localDate = LocalDate.of(2026, 12, 6),
                    scheduledAt = Instant.parse("2026-12-06T19:45:00Z"),
                    status = DoseStatus.TAKEN,
                    actedAt = Instant.parse("2026-12-06T19:46:00Z"),
                ),
                Dose(
                    id = doseId + 2,
                    ruleId = ruleId,
                    pillId = pillId,
                    localDate = LocalDate.of(2026, 12, 5),
                    scheduledAt = Instant.parse("2026-12-05T19:45:00Z"),
                    status = DoseStatus.MISSED,
                    actedAt = Instant.parse("2026-12-05T20:00:00Z"),
                ),
                Dose(
                    id = doseId + 3,
                    ruleId = ruleId + 100,
                    pillId = pillId + 100,
                    archivedPillName = "Deleted backup pill",
                    localDate = LocalDate.of(2026, 12, 4),
                    scheduledAt = Instant.parse("2026-12-04T19:45:00Z"),
                    status = DoseStatus.TAKEN,
                    actedAt = Instant.parse("2026-12-04T19:46:00Z"),
                ),
            )
        return BackupDatabase(
            pills = listOf(BackupPill(pill, Instant.parse("2026-11-01T09:30:00Z"))),
            rules = listOf(rule),
            doses = doses,
        )
    }

    @Test
    fun `P35 backup reads doses outside the snapshot window`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = LocalDate.of(2026, 10, 1))),
            )
            repository.refresh()
            val rule = repository.current().rules.single()
            val oldDose =
                requireNotNull(
                    repository.ensureDose(
                        rule,
                        Instant.parse("2026-10-01T06:00:00Z"),
                        zone,
                    ),
                )
            repository.markTaken(oldDose.id, oldDose.scheduledAt.plusSeconds(60))
            repository.ensureDose(rule, now, zone)
            repository.refresh()

            assertTrue(repository.current().doses.none { it.id == oldDose.id })

            val read = repository.readBackup()
            val backup = read.database

            assertEquals(0, read.skippedRows)
            assertEquals(2, backup.doses.size)
            val aged = backup.doses.single { it.id == oldDose.id }
            assertEquals(DoseStatus.TAKEN, aged.status)
            assertEquals(oldDose.scheduledAt, aged.scheduledAt)
            assertEquals(rule.id, backup.rules.single().id)
            assertEquals(
                "Aspirin",
                backup.pills
                    .single()
                    .pill.name,
            )
        }

    @Test
    fun `P35 export keeps a deleted pill's archived name on terminal history`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = LocalDate.of(2026, 12, 7))),
            )
            repository.refresh()
            val rule = repository.current().rules.single()
            val dose = requireNotNull(repository.ensureDose(rule, now, zone))
            repository.markTaken(dose.id, now.plusSeconds(30))

            repository.deletePill(rule.pillId)

            val read = repository.readBackup()
            val archived = read.database.doses.single()
            assertEquals(0, read.skippedRows)
            assertTrue(read.database.pills.isEmpty())
            assertTrue(read.database.rules.isEmpty())
            assertEquals("Aspirin", archived.archivedPillName)
            assertEquals(DoseStatus.TAKEN, archived.status)
        }

    @Test
    fun `P36 a database backup round-trips into a fresh database and survives reopen`() =
        runBlocking {
            val source = backup()
            val name = "backup-${System.nanoTime()}.db"
            try {
                val first = Db(context, name)
                try {
                    val firstRepository = PillsRepository(first, AppTime.fixed(clock), readScope = testReadScope())
                    firstRepository.replaceBackup(source)
                    val imported = firstRepository.readBackup()
                    assertEquals(source, imported.database)
                    assertEquals(0, imported.skippedRows)
                } finally {
                    first.close()
                }

                val reopened = Db(context, name)
                try {
                    val imported =
                        PillsRepository(reopened, AppTime.fixed(clock), readScope = testReadScope())
                            .readBackup()
                    assertEquals(source, imported.database)
                    assertEquals(0, imported.skippedRows)
                } finally {
                    reopened.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }

    @Test
    fun `P37 import replaces all local pills rules and doses`() =
        runBlocking {
            repository.replaceBackup(backup(pillId = 1, name = "Old", ruleId = 2, doseId = 10))
            val replacement = backup(pillId = 7, name = "New", ruleId = 3, doseId = 100)

            repository.replaceBackup(replacement)

            val read = repository.readBackup()
            assertEquals(replacement, read.database)
            assertEquals(0, read.skippedRows)
            assertEquals(listOf(7L), repository.current().pills.map { it.id })
            assertEquals(listOf(3L), repository.current().rules.map { it.id })
            assertEquals(
                setOf(100L, 101L, 102L, 103L),
                repository
                    .current()
                    .doses
                    .map { it.id }
                    .toSet(),
            )
        }

    @Test
    fun `P38 a failed import transaction leaves the old data intact`() =
        runBlocking {
            repository.replaceBackup(backup(pillId = 1, name = "Old", ruleId = 2, doseId = 10))
            val before = repository.readBackup()
            val beforeSnapshot = repository.current()
            db.writableDatabase.execSQL(
                "CREATE TRIGGER fail_import BEFORE INSERT ON doses " +
                    "BEGIN SELECT RAISE(ABORT, 'interrupted'); END",
            )

            assertThrows(SQLiteException::class.java) {
                runBlocking {
                    repository.replaceBackup(backup(pillId = 7, name = "New", ruleId = 3, doseId = 100))
                }
            }

            assertEquals(before, repository.readBackup())
            assertEquals(beforeSnapshot, repository.current())
        }

    @Test
    fun `P45 export clears custom ring sounds`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Custom sound", soundPath = "content://media/sound"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
            )

            val read = repository.readBackup()

            assertEquals(0, read.skippedRows)
            assertNull(
                read.database.pills
                    .single()
                    .pill.soundPath,
            )
        }

    @Test
    fun `P45 export omits a pending dose whose rule is gone`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = LocalDate.of(2026, 10, 1))),
            )
            repository.refresh()
            val rule = repository.current().rules.single()
            val oldDose =
                requireNotNull(
                    repository.ensureDose(
                        rule,
                        Instant.parse("2026-10-01T06:00:00Z"),
                        zone,
                    ),
                )
            repository.markTaken(oldDose.id, oldDose.scheduledAt.plusSeconds(60))
            repository.ensureDose(rule, now, zone)
            db.writableDatabase.delete(
                "alarm_rules",
                "id = ?",
                arrayOf(rule.id.toString()),
            )

            val read = repository.readBackup()

            assertEquals(1, read.skippedRows)
            assertEquals(listOf(oldDose.id), read.database.doses.map { it.id })
            assertTrue(read.database.rules.isEmpty())
        }

    @Test
    fun `P45 export counts an unreadable rule`() =
        runBlocking {
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
            )
            db.writableDatabase.execSQL("UPDATE alarm_rules SET start_date = 'not-a-date'")

            val read = repository.readBackup()

            assertEquals(1, read.skippedRows)
            assertTrue(read.database.rules.isEmpty())
            assertEquals(1, read.database.pills.size)
        }
}
