package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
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
    ) = BackupPill(Pill(id = id, name = name), createdAt)

    private fun rule(
        id: Long,
        pillId: Long,
    ) = AlarmRule(id = id, pillId = pillId)

    private fun dose(
        id: Long,
        ruleId: Long,
        pillId: Long,
        date: LocalDate = localDate,
    ) = Dose(
        id = id,
        ruleId = ruleId,
        pillId = pillId,
        localDate = date,
        scheduledAt = scheduledAt,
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
}
