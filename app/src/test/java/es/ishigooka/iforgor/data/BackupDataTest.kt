package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class BackupDataTest {
    private val createdAt = Instant.parse("2026-12-01T10:00:00Z")
    private val localDate = LocalDate.of(2026, 12, 7)
    private val scheduledAt = Instant.parse("2026-12-07T07:00:00Z")

    private fun pill(
        id: Long,
        name: String = "Aspirin",
        soundPath: String? = null,
        createdAt: Instant = this.createdAt,
    ) = BackupPill(Pill(id = id, name = name, soundPath = soundPath), createdAt)

    private fun rule(
        id: Long,
        pillId: Long,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
    ) = AlarmRule(
        id = id,
        pillId = pillId,
        startDate = startDate,
        endDate = endDate,
    )

    private fun dose(
        id: Long,
        ruleId: Long,
        pillId: Long,
        date: LocalDate = localDate,
        status: DoseStatus = DoseStatus.PENDING,
        actedAt: Instant? = null,
        scheduledAt: Instant = this.scheduledAt,
        archivedPillName: String? = null,
    ) = Dose(
        id = id,
        ruleId = ruleId,
        pillId = pillId,
        archivedPillName = archivedPillName,
        localDate = date,
        scheduledAt = scheduledAt,
        status = status,
        actedAt = actedAt,
    )

    @Test
    fun `P39 duplicate pill ids are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(pills = listOf(pill(1, "A"), pill(1, "B")))
        }
    }

    @Test
    fun `P39 a rule without its pill is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(pills = listOf(pill(1)), rules = listOf(rule(3, 2)))
        }
    }

    @Test
    fun `P39 duplicate rule ids are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1), rule(3, 1)),
            )
        }
    }

    @Test
    fun `P39 duplicate dose ids are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses =
                    listOf(
                        dose(100, 3, 1, LocalDate.of(2026, 12, 7)),
                        dose(100, 3, 1, LocalDate.of(2026, 12, 8)),
                    ),
            )
        }
    }

    @Test
    fun `P39 two doses for one rule and date are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(100, 3, 1), dose(101, 3, 1)),
            )
        }
    }

    @Test
    fun `P39 a dose whose rule belongs to another pill is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1), pill(2)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(100, 3, 2)),
            )
        }
    }

    @Test
    fun `P43 ids above the import ceiling are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(pills = listOf(pill(Long.MAX_VALUE)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(pills = listOf(pill(1)), rules = listOf(rule(1L shl 32, 1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(1L shl 32, 3, 1)),
            )
        }
    }

    @Test
    fun `P43 dates must be supported and course windows ordered`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1, startDate = LocalDate.of(300_000_000, 1, 1))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules =
                    listOf(
                        rule(
                            3,
                            1,
                            startDate = LocalDate.of(2026, 12, 10),
                            endDate = LocalDate.of(2026, 12, 1),
                        ),
                    ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(100, 3, 1, date = LocalDate.MAX)),
            )
        }
    }

    @Test
    fun `P43 instant and text ranges are bounded`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(pills = listOf(pill(1, createdAt = Instant.MAX)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(100, 3, 1, scheduledAt = Instant.MAX)),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1, name = "x".repeat(BackupLimits.MAX_NAME_LENGTH + 1))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills =
                    listOf(
                        BackupPill(
                            Pill(id = 1, name = "Aspirin", notes = "x".repeat(BackupLimits.MAX_NOTES_LENGTH + 1)),
                            createdAt,
                        ),
                    ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses =
                    listOf(
                        dose(
                            100,
                            3,
                            1,
                            archivedPillName = "x".repeat(BackupLimits.MAX_NAME_LENGTH + 1),
                        ),
                    ),
            )
        }
    }

    @Test
    fun `P43 a custom ring sound is not part of the restore envelope`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1, soundPath = "content://media/sound")),
            )
        }
    }

    @Test
    fun `P44 a pending dose without its rule is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                doses = listOf(dose(100, 3, 1)),
            )
        }
    }

    @Test
    fun `P44 terminal history may outlive its rule`() {
        val database =
            BackupDatabase(
                pills = listOf(pill(1)),
                doses =
                    listOf(
                        dose(
                            100,
                            3,
                            1,
                            status = DoseStatus.TAKEN,
                            actedAt = scheduledAt.plusSeconds(60),
                        ),
                    ),
            )

        assertEquals(DoseStatus.TAKEN, database.doses.single().status)
    }

    @Test
    fun `P44 terminal history may outlive its pill and keep its archived name`() {
        val database =
            BackupDatabase(
                doses =
                    listOf(
                        dose(
                            100,
                            3,
                            1,
                            status = DoseStatus.TAKEN,
                            actedAt = scheduledAt.plusSeconds(60),
                            archivedPillName = "Aspirin",
                        ),
                    ),
            )

        assertEquals("Aspirin", database.doses.single().archivedPillName)
    }

    @Test
    fun `P44 an archived name requires a deleted pill and a terminal dose`() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses =
                    listOf(
                        dose(
                            100,
                            3,
                            1,
                            status = DoseStatus.TAKEN,
                            actedAt = scheduledAt.plusSeconds(60),
                            archivedPillName = "Aspirin",
                        ),
                    ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupDatabase(
                pills = listOf(pill(1)),
                rules = listOf(rule(3, 1)),
                doses = listOf(dose(100, 3, 1, archivedPillName = "Aspirin")),
            )
        }
    }
}
