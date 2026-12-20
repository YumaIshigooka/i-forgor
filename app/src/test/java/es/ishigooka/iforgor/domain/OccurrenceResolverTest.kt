package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class OccurrenceResolverTest {
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val rule =
        AlarmRule(
            id = 1L,
            pillId = 10L,
            defaultTime = LocalTime.of(8, 0),
        )
    private val now = Instant.parse("2026-12-07T06:00:00Z") // 07:00 Madrid

    private fun dose(
        date: LocalDate = LocalDate.of(2026, 12, 7),
        scheduledAt: Instant = Instant.parse("2026-12-07T07:00:00Z"),
        status: DoseStatus = DoseStatus.PENDING,
    ) = Dose(
        id = 1L,
        ruleId = rule.id,
        pillId = rule.pillId,
        localDate = date,
        scheduledAt = scheduledAt,
        status = status,
    )

    @Test
    fun `next skips a terminal occurrence and finds the following one`() {
        val taken = dose(status = DoseStatus.TAKEN)

        val next = OccurrenceResolver(listOf(taken), zone).next(rule, now)

        assertEquals(LocalDate.of(2026, 12, 8), next?.occurrence?.localDate)
        assertEquals(Instant.parse("2026-12-08T07:00:00Z"), next?.occurrence?.scheduledAt)
        assertNull(next?.dose)
    }

    @Test
    fun `next returns a pending row because it still owns its occurrence`() {
        val pending = dose()

        val next = OccurrenceResolver(listOf(pending), zone).next(rule, now)

        assertEquals(pending, next?.dose)
        assertFalse(next!!.terminal)
    }

    @Test
    fun `next plans the occurrence when no row exists`() {
        val next = OccurrenceResolver(emptyList(), zone).next(rule, now)

        assertEquals(Instant.parse("2026-12-07T07:00:00Z"), next?.occurrence?.scheduledAt)
        assertNull(next?.dose)
    }

    @Test
    fun `on returns the row for that local date`() {
        val row = dose(status = DoseStatus.MISSED)

        val resolved = OccurrenceResolver(listOf(row), zone).on(rule, row.localDate)

        assertEquals(row, resolved?.dose)
        assertTrue(resolved!!.terminal)
    }

    @Test
    fun `a future terminal row does not block catch-up`() {
        val futureTaken =
            dose(
                date = LocalDate.of(2026, 12, 8),
                scheduledAt = Instant.parse("2026-12-08T07:00:00Z"),
                status = DoseStatus.TAKEN,
            )

        assertFalse(
            OccurrenceResolver(listOf(futureTaken), zone)
                .blocksCatchUp(rule, LocalDate.of(2026, 12, 7), now),
        )
    }

    @Test
    fun `a future pending row still blocks catch-up`() {
        val futurePending =
            dose(
                date = LocalDate.of(2026, 12, 8),
                scheduledAt = Instant.parse("2026-12-08T07:00:00Z"),
            )

        assertTrue(
            OccurrenceResolver(listOf(futurePending), zone)
                .blocksCatchUp(rule, LocalDate.of(2026, 12, 7), now),
        )
    }

    @Test
    fun `a zone-shifted future terminal row still blocks catch-up`() {
        val shifted =
            dose(
                date = LocalDate.of(2026, 12, 8),
                scheduledAt = Instant.parse("2026-12-07T18:00:00Z"),
                status = DoseStatus.TAKEN,
            )

        assertTrue(
            OccurrenceResolver(listOf(shifted), zone)
                .blocksCatchUp(rule, LocalDate.of(2026, 12, 7), now),
        )
    }
}
