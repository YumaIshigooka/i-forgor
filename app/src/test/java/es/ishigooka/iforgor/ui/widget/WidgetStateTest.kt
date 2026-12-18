package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class WidgetStateTest {
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 13)

    private fun dose(
        id: Long,
        pillId: Long = 1L,
        status: DoseStatus = DoseStatus.PENDING,
        scheduledAt: Instant = now,
        snoozedUntil: Instant? = null,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        localDate = today,
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
    )

    private fun snapshot(vararg doses: Dose) =
        Snapshot(
            pills = listOf(Pill(id = 1L, name = "Aspirin")),
            doses = doses.toList(),
        )

    @Test
    fun `next doses are the earliest pending by effective due time`() {
        val later = dose(1L, scheduledAt = now.plusSeconds(3600))
        val earlier = dose(2L, scheduledAt = now.plusSeconds(60))

        val state = widgetState(snapshot(later, earlier))

        assertEquals(listOf(2L, 1L), state.doses.map { it.doseId })
    }

    @Test
    fun `a snoozed dose sorts by its snooze target`() {
        val snoozed =
            dose(
                1L,
                scheduledAt = now.minusSeconds(3600),
                snoozedUntil = now.plusSeconds(600),
            )
        val later = dose(2L, scheduledAt = now.plusSeconds(3600))

        val state = widgetState(snapshot(later, snoozed))

        assertEquals(listOf(1L, 2L), state.doses.map { it.doseId })
    }

    @Test
    fun `terminal doses are ignored`() {
        val taken = dose(1L, status = DoseStatus.TAKEN)
        val pending = dose(2L)

        val state = widgetState(snapshot(taken, pending))

        assertEquals(listOf(2L), state.doses.map { it.doseId })
    }

    @Test
    fun `at most two doses are shown`() {
        val state =
            widgetState(
                snapshot(dose(1L), dose(2L), dose(3L)),
            )

        assertEquals(2, state.doses.size)
        assertEquals(listOf(1L, 2L), state.doses.map { it.doseId })
    }

    @Test
    fun `an empty snapshot has an empty state`() {
        val state = widgetState(Snapshot())

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `an unknown pill keeps a null name for the widget to label`() {
        val state = widgetState(snapshot(dose(1L, pillId = 9L)))

        assertNull(state.doses.single().pillName)
    }
}
