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

class DayRowsTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 13)
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")
    private val zone: ZoneId = ZoneId.of("UTC")

    private fun pill(active: Boolean = true) = Pill(id = 1L, name = "Aspirin", active = active)

    private fun rule(
        enabled: Boolean = true,
        time: LocalTime = LocalTime.of(12, 0),
    ) = AlarmRule(
        id = 1L,
        pillId = 1L,
        defaultTime = time,
        enabled = enabled,
    )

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

    private fun rowsFor(
        date: LocalDate,
        doses: List<Dose> = emptyList(),
        pills: Map<Long, Pill> = mapOf(1L to pill()),
        rules: List<AlarmRule> = emptyList(),
    ): List<DayRow> = dayRows(DayIndex(doses, pills, rules, zone), date, today, now)

    private fun DayRow.existingDoseId(): Long? = (target as? DoseTarget.Existing)?.doseId

    @Test
    fun `a future date projects active rules read-only`() {
        val date = today.plusDays(1)

        val rows = rowsFor(date, rules = listOf(rule()))

        assertEquals(1, rows.size)
        assertEquals(Instant.parse("2026-12-14T12:00:00Z"), rows.single().dueAt)
        assertEquals(DayState.UPCOMING, rows.single().state)
        assertTrue(rows.single().actions.isEmpty())
    }

    @Test
    fun `a past date never projects an occurrence`() {
        assertTrue(rowsFor(today.minusDays(1), rules = listOf(rule())).isEmpty())
    }

    @Test
    fun `today and future keep only current pills`() {
        val yesterday = dose(1L, pillId = 9L, date = today.minusDays(1), status = DoseStatus.TAKEN)
        val todayDose = dose(2L, pillId = 9L, date = today, status = DoseStatus.TAKEN)
        val tomorrowDose = dose(3L, pillId = 9L, date = today.plusDays(1), status = DoseStatus.TAKEN)

        assertEquals(1, rowsFor(today.minusDays(1), doses = listOf(yesterday)).size)
        assertTrue(rowsFor(today, doses = listOf(todayDose)).isEmpty())
        assertTrue(rowsFor(today.plusDays(1), doses = listOf(tomorrowDose)).isEmpty())
    }

    @Test
    fun `disabled rules and paused pills are not projected`() {
        val date = today.plusDays(1)

        assertTrue(rowsFor(date, rules = listOf(rule(enabled = false))).isEmpty())
        assertTrue(rowsFor(date, pills = mapOf(1L to pill(active = false))).isEmpty())
    }

    @Test
    fun `materialized future rows are read-only too`() {
        val date = today.plusDays(1)
        val dose = dose(1L, date = date, scheduledAt = date.atTime(9, 0).atZone(zone).toInstant())

        val rows = rowsFor(date, doses = listOf(dose), rules = listOf(rule()))

        assertEquals(1, rows.size)
        assertTrue(rows.single().actions.isEmpty())
    }

    @Test
    fun `R4 a pending dose offers snooze only once due`() {
        val due = dose(1L, scheduledAt = now.minusSeconds(60))
        val future = dose(2L, scheduledAt = now.plusSeconds(3600))

        val byId = rowsFor(today, doses = listOf(due, future)).associateBy { it.existingDoseId() }

        assertEquals(
            listOf(DoseAction.TAKE, DoseAction.SKIP, DoseAction.SNOOZE),
            byId.getValue(1L).actions,
        )
        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(2L).actions)
        assertEquals(DayState.PENDING, byId.getValue(1L).state)
    }

    @Test
    fun `P13 missed doses allow late take and skip only`() {
        val missed = dose(3L, status = DoseStatus.MISSED)
        val taken = dose(4L, status = DoseStatus.TAKEN)

        val byId = rowsFor(today, doses = listOf(missed, taken)).associateBy { it.existingDoseId() }

        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), byId.getValue(3L).actions)
        assertTrue(byId.getValue(3L).late)
        assertTrue(byId.getValue(4L).actions.isEmpty())
        assertTrue(!byId.getValue(4L).late)
    }

    @Test
    fun `rows are ordered by effective due time`() {
        val late = dose(1L, scheduledAt = now.plusSeconds(3600))
        val early = dose(2L, scheduledAt = now.plusSeconds(60))

        assertEquals(
            listOf(2L, 1L),
            rowsFor(today, doses = listOf(late, early)).map { it.existingDoseId() },
        )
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

        val rows = rowsFor(today, doses = listOf(later, snoozed))

        assertEquals(listOf(1L, 2L), rows.map { it.existingDoseId() })
        assertEquals(DayState.SNOOZED, rows.first().state)
    }

    @Test
    fun `a future occurrence later today is projected with early actions`() {
        val rows = rowsFor(today, rules = listOf(rule()))

        val row = rows.single()
        assertTrue(row.target is DoseTarget.Scheduled)
        assertEquals(DayState.UPCOMING, row.state)
        assertEquals(Instant.parse("2026-12-13T12:00:00Z"), row.dueAt)
        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), row.actions)
    }

    @Test
    fun `a taken occurrence is not projected again`() {
        val taken = dose(1L, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"), status = DoseStatus.TAKEN)

        val rows = rowsFor(today, doses = listOf(taken), rules = listOf(rule()))

        assertEquals(1, rows.size)
        assertEquals(1L, rows.single().existingDoseId())
    }

    @Test
    fun `a past missed row keeps its late actions`() {
        val missed = dose(1L, date = today.minusDays(1), status = DoseStatus.MISSED)

        val row = rowsFor(today.minusDays(1), doses = listOf(missed)).single()

        assertEquals(DayState.MISSED, row.state)
        assertTrue(row.late)
        assertEquals(listOf(DoseAction.TAKE, DoseAction.SKIP), row.actions)
    }

    @Test
    fun `a deleted pill with no archived name is labelled deleted`() {
        val dose = dose(1L, pillId = 9L, date = today.minusDays(1), status = DoseStatus.TAKEN)

        val row = rowsFor(today.minusDays(1), doses = listOf(dose), pills = emptyMap()).single()

        assertEquals(PillLabel.Deleted, row.pillLabel)
    }

    @Test
    fun `a deleted pill uses its archived name`() {
        val dose =
            dose(
                1L,
                pillId = 9L,
                date = today.minusDays(1),
                status = DoseStatus.TAKEN,
                archivedPillName = "Aspirin",
            )

        val row = rowsFor(today.minusDays(1), doses = listOf(dose), pills = emptyMap()).single()

        assertEquals(PillLabel.Named("Aspirin"), row.pillLabel)
    }

    @Test
    fun `a live pill name wins over an archived name`() {
        val dose =
            dose(
                1L,
                status = DoseStatus.TAKEN,
                archivedPillName = "Old name",
            )

        val row = rowsFor(today, doses = listOf(dose)).single()

        assertEquals(PillLabel.Named("Aspirin"), row.pillLabel)
    }
}
