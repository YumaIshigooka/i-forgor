package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class HistoryViewTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 13)
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")

    private fun dose(
        id: Long,
        pillId: Long = 1L,
        date: LocalDate = today,
        scheduledAt: Instant = now,
        status: DoseStatus = DoseStatus.PENDING,
        snoozedUntil: Instant? = null,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        localDate = date,
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
    )

    private fun pills() = mapOf(1L to Pill(id = 1L, name = "Aspirin"))

    @Test
    fun `actions follow status and due time`() {
        val due = dose(1L, scheduledAt = now.minusSeconds(60))
        val future = dose(2L, scheduledAt = now.plusSeconds(3600))
        val missed = dose(3L, status = DoseStatus.MISSED)
        val taken = dose(4L, status = DoseStatus.TAKEN)

        val view = historyView(listOf(due, future, missed, taken), pills(), today, now)
        val byId = view.today.associateBy { it.dose.id }

        assertEquals(setOf(DoseAction.TAKE, DoseAction.SKIP, DoseAction.SNOOZE), byId.getValue(1L).actions)
        assertEquals(setOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(2L).actions)
        assertEquals(setOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(3L).actions)
        assertTrue(byId.getValue(4L).actions.isEmpty())
    }

    @Test
    fun `history is grouped by day and counts the gap before each day`() {
        val doses =
            listOf(
                dose(1L, date = today.minusDays(1)),
                dose(2L, date = today.minusDays(4)),
            )

        val view = historyView(doses, pills(), today, now)

        assertEquals(
            listOf(today.minusDays(1), today.minusDays(4)),
            view.days.map { it.date },
        )
        assertEquals(0, view.days[0].gapBefore)
        assertEquals(2, view.days[1].gapBefore)
        assertTrue(view.today.isEmpty())
    }

    @Test
    fun `rows are ordered by effective due time`() {
        val late = dose(1L, scheduledAt = now.plusSeconds(3600))
        val early = dose(2L, scheduledAt = now.plusSeconds(60))

        val view = historyView(listOf(late, early), pills(), today, now)

        assertEquals(listOf(2L, 1L), view.today.map { it.dose.id })
    }

    @Test
    fun `a snoozed dose is ordered by its snooze target`() {
        val snoozed =
            dose(
                1L,
                scheduledAt = now.minusSeconds(3600),
                snoozedUntil = now.plusSeconds(600),
            )
        val later = dose(2L, scheduledAt = now.plusSeconds(3600))

        val view = historyView(listOf(later, snoozed), pills(), today, now)

        assertEquals(listOf(1L, 2L), view.today.map { it.dose.id })
    }

    @Test
    fun `the history window is bounded`() {
        val inside = dose(1L, date = today.minusDays(30))
        val outside = dose(2L, date = today.minusDays(31))

        val view = historyView(listOf(inside, outside), pills(), today, now)

        assertEquals(listOf(today.minusDays(30)), view.days.map { it.date })
    }

    @Test
    fun `an unknown pill keeps a null name for the screen to label`() {
        val view = historyView(listOf(dose(1L, pillId = 9L)), emptyMap(), today, now)

        assertNull(view.today.single().pillName)
    }
}
