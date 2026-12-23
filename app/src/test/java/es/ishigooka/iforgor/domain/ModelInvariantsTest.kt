package es.ishigooka.iforgor.domain

import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ModelInvariantsTest {
    @Test
    fun `P30 pill and dose invariants`() {
        assertThrows(IllegalArgumentException::class.java) {
            Pill(name = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Pill(name = "Aspirin", unitsPerDose = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Pill(name = "Aspirin", stockCount = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(autoSnoozeCount = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(snoozeCount = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(status = DoseStatus.PENDING, actedAt = Instant.EPOCH)
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(status = DoseStatus.TAKEN, snoozedUntil = Instant.EPOCH)
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(archivedPillName = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(archivedPillName = "x".repeat(Pill.MAX_NAME_LENGTH + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            dose(status = DoseStatus.PENDING, archivedPillName = "Aspirin")
        }
    }

    private fun dose(
        status: DoseStatus = DoseStatus.PENDING,
        actedAt: Instant? = null,
        snoozedUntil: Instant? = null,
        autoSnoozeCount: Int = 0,
        snoozeCount: Int = 0,
        archivedPillName: String? = null,
    ): Dose =
        Dose(
            ruleId = 1,
            pillId = 1,
            archivedPillName = archivedPillName,
            localDate = LocalDate.of(2026, 12, 7),
            scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
            status = status,
            actedAt = actedAt,
            snoozedUntil = snoozedUntil,
            autoSnoozeCount = autoSnoozeCount,
            snoozeCount = snoozeCount,
        )
}
