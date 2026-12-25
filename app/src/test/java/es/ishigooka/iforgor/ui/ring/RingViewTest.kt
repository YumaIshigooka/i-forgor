package es.ishigooka.iforgor.ui.ring

import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class RingViewTest {
    private val date: LocalDate = LocalDate.of(2026, 12, 7)
    private val at: Instant = Instant.parse("2026-12-07T07:00:00Z")

    private fun dose(
        id: Long,
        pillId: Long,
        status: DoseStatus = DoseStatus.PENDING,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        localDate = date,
        scheduledAt = at,
        status = status,
    )

    @Test
    fun `the view joins the ringing doses and keeps every pending dose`() {
        val snapshot =
            Snapshot(
                pills = listOf(Pill(id = 1L, name = "Aspirin")),
                doses =
                    listOf(
                        dose(1L, 1L),
                        dose(2L, 1L),
                        dose(3L, 2L, status = DoseStatus.TAKEN),
                    ),
            )

        val view = requireNotNull(ringView(snapshot, listOf(1L)))

        assertEquals(listOf(1L), view.doses.map { it.id })
        assertEquals("Aspirin", view.pills[1L]?.name)
        assertEquals(setOf(1L, 2L), view.pendingDoses.map { it.id }.toSet())
    }

    @Test
    fun `no matching dose means no view`() {
        assertNull(ringView(Snapshot(), listOf(1L)))
        assertNull(ringView(Snapshot(), emptyList()))
    }
}
