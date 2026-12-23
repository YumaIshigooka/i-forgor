package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseTarget
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
        archivedPillName: String? = null,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        archivedPillName = archivedPillName,
        localDate = date,
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
    )

    private fun pills() = mapOf(1L to Pill(id = 1L, name = "Aspirin"))

    private fun TodayRow.existingDoseId(): Long? = (target as? DoseTarget.Existing)?.doseId

    private fun rule(time: LocalTime) = AlarmRule(id = 1L, pillId = 1L, defaultTime = time)

    @Test
    fun `R4 a pending dose offers snooze only once due`() {
        val due = dose(1L, scheduledAt = now.minusSeconds(60))
        val future = dose(2L, scheduledAt = now.plusSeconds(3600))

        val view = historyView(listOf(due, future), pills(), today, now)
        val byId = view.today.associateBy { it.existingDoseId() }

        assertEquals(
            listOf(DoseAction.TAKE, DoseAction.SKIP, DoseAction.SNOOZE),
            byId.getValue(1L).actions,
        )
        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(2L).actions)
        assertEquals(TodayState.PENDING, byId.getValue(1L).state)
    }

    @Test
    fun `P13 missed doses allow late take and skip only`() {
        val missed = dose(3L, status = DoseStatus.MISSED)
        val taken = dose(4L, status = DoseStatus.TAKEN)

        val view = historyView(listOf(missed, taken), pills(), today, now)
        val byId = view.today.associateBy { it.existingDoseId() }

        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(3L).actions)
        assertTrue(byId.getValue(3L).late)
        assertTrue(byId.getValue(4L).actions.isEmpty())
        assertTrue(!byId.getValue(4L).late)
    }

    @Test
    fun `a gap is counted when the newest day is older than yesterday`() {
        val view =
            historyView(
                listOf(dose(1L, date = today.minusDays(5))),
                pills(),
                today,
                now,
            )

        assertEquals(4, view.days.single().gapBefore)
    }

    @Test
    fun `P13 missed rows in history keep their late action`() {
        val missed = dose(1L, date = today.minusDays(2), status = DoseStatus.MISSED)

        val row =
            historyView(listOf(missed), pills(), today, now)
                .days
                .single()
                .rows
                .single()

        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), row.actions)
        assertTrue(row.late)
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

        assertEquals(listOf(2L, 1L), view.today.map { it.existingDoseId() })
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

        assertEquals(listOf(1L, 2L), view.today.map { it.existingDoseId() })
        assertEquals(TodayState.SNOOZED, view.today.first().state)
    }

    @Test
    fun `a future occurrence later today is projected with early actions`() {
        val rule = rule(LocalTime.of(12, 0))

        val view =
            historyView(
                doses = emptyList(),
                pills = pills(),
                today = today,
                now = now,
                rules = listOf(rule),
                zone = ZoneId.of("UTC"),
            )

        val row = view.today.single()
        assertTrue(row.target is DoseTarget.Scheduled)
        assertEquals(TodayState.UPCOMING, row.state)
        assertEquals(Instant.parse("2026-12-13T12:00:00Z"), row.dueAt)
        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), row.actions)
    }

    @Test
    fun `a taken occurrence is not projected again`() {
        val taken = dose(1L, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"), status = DoseStatus.TAKEN)
        val rule = rule(LocalTime.of(12, 0))

        val view =
            historyView(
                doses = listOf(taken),
                pills = pills(),
                today = today,
                now = now,
                rules = listOf(rule),
                zone = ZoneId.of("UTC"),
            )

        assertEquals(1, view.today.size)
        assertEquals(
            1L,
            view.today
                .single()
                .existingDoseId(),
        )
    }

    @Test
    fun `a past occurrence without a row is not projected`() {
        val rule = rule(LocalTime.of(9, 0))

        val view =
            historyView(
                doses = emptyList(),
                pills = pills(),
                today = today,
                now = now,
                rules = listOf(rule),
                zone = ZoneId.of("UTC"),
            )

        assertTrue(view.today.isEmpty())
    }

    @Test
    fun `the history window is bounded`() {
        val inside = dose(1L, date = today.minusDays(30))
        val outside = dose(2L, date = today.minusDays(31))

        val view = historyView(listOf(inside, outside), pills(), today, now)

        assertEquals(listOf(today.minusDays(30)), view.days.map { it.date })
    }

    @Test
    fun `a dose with no pill and no archived name is labelled deleted`() {
        val view = historyView(listOf(dose(1L, pillId = 9L)), emptyMap(), today, now)

        assertEquals(PillLabel.Deleted, view.today.single().pillLabel)
    }

    @Test
    fun `a deleted pill uses its archived name on today and history rows`() {
        val archived =
            dose(
                1L,
                pillId = 9L,
                status = DoseStatus.TAKEN,
                archivedPillName = "Aspirin",
            )
        val previous =
            dose(
                2L,
                pillId = 9L,
                date = today.minusDays(1),
                status = DoseStatus.TAKEN,
                archivedPillName = "Aspirin",
            )

        val view = historyView(listOf(archived, previous), emptyMap(), today, now)

        assertEquals(PillLabel.Named("Aspirin"), view.today.single().pillLabel)
        assertEquals(
            PillLabel.Named("Aspirin"),
            view.days
                .single()
                .rows
                .single()
                .pillLabel,
        )
    }

    @Test
    fun `a live pill name wins over an archived name`() {
        val dose =
            dose(
                1L,
                status = DoseStatus.TAKEN,
                archivedPillName = "Old name",
            )

        val view = historyView(listOf(dose), pills(), today, now)

        assertEquals(PillLabel.Named("Aspirin"), view.today.single().pillLabel)
    }
}
