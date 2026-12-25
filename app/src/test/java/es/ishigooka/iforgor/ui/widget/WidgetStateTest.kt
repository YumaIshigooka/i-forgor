package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.ui.common.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class WidgetStateTest {
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 12, 13)
    private val zone: ZoneId = ZoneId.of("UTC")

    private fun dose(
        id: Long,
        pillId: Long = 1L,
        status: DoseStatus = DoseStatus.PENDING,
        scheduledAt: Instant = now,
        snoozedUntil: Instant? = null,
        localDate: LocalDate = today,
        ruleId: Long = id,
    ) = Dose(
        id = id,
        ruleId = ruleId,
        pillId = pillId,
        localDate = localDate,
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
    )

    private fun rule(
        time: LocalTime,
        id: Long = 1L,
        enabled: Boolean = true,
    ) = AlarmRule(id = id, pillId = 1L, defaultTime = time, enabled = enabled)

    private fun snapshot(
        vararg doses: Dose,
        rules: List<AlarmRule> = emptyList(),
    ) = Snapshot(
        pills = listOf(Pill(id = 1L, name = "Aspirin")),
        rules = rules,
        doses = doses.toList(),
    )

    @Test
    fun `today's pending rows sort by effective due time`() {
        val later = dose(1L, scheduledAt = now.plusSeconds(3600))
        val earlier = dose(2L, scheduledAt = now.plusSeconds(60))

        val state = widgetState(snapshot(later, earlier), now, zone)

        assertEquals(listOf(earlier.scheduledAt, later.scheduledAt), state.doses.map { it.dueAt })
        assertEquals(listOf(WidgetDoseTag.UPCOMING, WidgetDoseTag.UPCOMING), state.doses.map { it.tag })
    }

    @Test
    fun `a snoozed dose is tagged snoozed and sorts by its target`() {
        val snoozed =
            dose(
                1L,
                scheduledAt = now.minusSeconds(3600),
                snoozedUntil = now.plusSeconds(600),
            )
        val later = dose(2L, scheduledAt = now.plusSeconds(3600))

        val state = widgetState(snapshot(later, snoozed), now, zone)

        assertEquals(listOf(snoozed.snoozedUntil, later.scheduledAt), state.doses.map { it.dueAt })
        assertEquals(listOf(WidgetDoseTag.SNOOZED, WidgetDoseTag.UPCOMING), state.doses.map { it.tag })
    }

    @Test
    fun `taken and skipped doses are ignored`() {
        val taken = dose(1L, status = DoseStatus.TAKEN)
        val skipped = dose(2L, status = DoseStatus.SKIPPED)
        val pending = dose(3L)

        val state = widgetState(snapshot(taken, skipped, pending), now, zone)

        assertEquals(listOf(pending.scheduledAt), state.doses.map { it.dueAt })
    }

    @Test
    fun `at most two doses are shown`() {
        val second = dose(2L, scheduledAt = now.plusSeconds(120))
        val first = dose(1L, scheduledAt = now.plusSeconds(60))
        val third = dose(3L, scheduledAt = now.plusSeconds(180))

        val state = widgetState(snapshot(third, second, first), now, zone)

        assertEquals(listOf(first.scheduledAt, second.scheduledAt), state.doses.map { it.dueAt })
    }

    @Test
    fun `an empty snapshot has an empty state`() {
        val state = widgetState(Snapshot(), now, zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `today's rule is projected when no dose row exists`() {
        val rule = rule(LocalTime.of(12, 0))

        val state = widgetState(snapshot(rules = listOf(rule)), now, zone)

        val item = state.doses.single()
        assertEquals(Instant.parse("2026-12-13T12:00:00Z"), item.dueAt)
        assertEquals(WidgetDoseTag.UPCOMING, item.tag)
    }

    @Test
    fun `tomorrow's rule is not projected`() {
        val rule = rule(LocalTime.of(9, 0))

        val state = widgetState(snapshot(rules = listOf(rule)), now, zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `a taken today occurrence does not show tomorrow's pill`() {
        val rule = rule(LocalTime.of(9, 0))
        val taken =
            dose(
                1L,
                status = DoseStatus.TAKEN,
                scheduledAt = Instant.parse("2026-12-13T09:00:00Z"),
                localDate = today,
                ruleId = rule.id,
            )

        val state = widgetState(snapshot(taken, rules = listOf(rule)), now, zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `a skipped today occurrence does not show tomorrow's pill`() {
        val rule = rule(LocalTime.of(12, 0))
        val skipped =
            dose(
                1L,
                status = DoseStatus.SKIPPED,
                scheduledAt = Instant.parse("2026-12-13T12:00:00Z"),
                localDate = today,
                ruleId = rule.id,
            )

        val state = widgetState(snapshot(skipped, rules = listOf(rule)), now, zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `a missed row from today is tagged missed`() {
        val missed = dose(1L, status = DoseStatus.MISSED, scheduledAt = now.minusSeconds(3600))

        val state = widgetState(snapshot(missed), now, zone)

        assertEquals(WidgetDoseTag.MISSED, state.doses.single().tag)
        assertEquals(missed.scheduledAt, state.doses.single().dueAt)
    }

    @Test
    fun `yesterday's missed row survives until 03_00`() {
        val missed =
            dose(
                1L,
                status = DoseStatus.MISSED,
                scheduledAt = Instant.parse("2026-12-12T23:50:00Z"),
                localDate = LocalDate.of(2026, 12, 12),
            )

        val state = widgetState(snapshot(missed), now = Instant.parse("2026-12-13T02:00:00Z"), zone)

        assertEquals(WidgetDoseTag.MISSED, state.doses.single().tag)
    }

    @Test
    fun `a pending row from yesterday is tagged missed during the grace`() {
        val pending =
            dose(
                1L,
                scheduledAt = Instant.parse("2026-12-12T20:00:00Z"),
                localDate = LocalDate.of(2026, 12, 12),
            )

        val state = widgetState(snapshot(pending), now = Instant.parse("2026-12-13T01:00:00Z"), zone)

        assertEquals(WidgetDoseTag.MISSED, state.doses.single().tag)
    }

    @Test
    fun `a pending row from yesterday drops after the grace`() {
        val pending =
            dose(
                1L,
                scheduledAt = Instant.parse("2026-12-12T20:00:00Z"),
                localDate = LocalDate.of(2026, 12, 12),
            )

        val state = widgetState(snapshot(pending), now = Instant.parse("2026-12-13T04:00:00Z"), zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `yesterday's missed row drops at 03_00`() {
        val missed =
            dose(
                1L,
                status = DoseStatus.MISSED,
                scheduledAt = Instant.parse("2026-12-12T23:50:00Z"),
                localDate = LocalDate.of(2026, 12, 12),
            )

        val state = widgetState(snapshot(missed), now = Instant.parse("2026-12-13T03:00:00Z"), zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `a snoozed row from yesterday is shown at today's target`() {
        val snoozed =
            dose(
                1L,
                scheduledAt = Instant.parse("2026-12-12T23:50:00Z"),
                snoozedUntil = Instant.parse("2026-12-13T08:00:00Z"),
                localDate = LocalDate.of(2026, 12, 12),
            )

        val state = widgetState(snapshot(snoozed), now = Instant.parse("2026-12-13T04:00:00Z"), zone)

        val item = state.doses.single()
        assertEquals(WidgetDoseTag.SNOOZED, item.tag)
        assertEquals(Instant.parse("2026-12-13T08:00:00Z"), item.dueAt)
    }

    @Test
    fun `a snoozed row from today survives a target after midnight`() {
        val snoozed =
            dose(
                1L,
                scheduledAt = Instant.parse("2026-12-13T23:00:00Z"),
                snoozedUntil = Instant.parse("2026-12-14T00:10:00Z"),
                localDate = today,
            )

        val state = widgetState(snapshot(snoozed), now = Instant.parse("2026-12-13T23:00:00Z"), zone)

        val item = state.doses.single()
        assertEquals(WidgetDoseTag.SNOOZED, item.tag)
        assertEquals(Instant.parse("2026-12-14T00:10:00Z"), item.dueAt)
    }

    @Test
    fun `a pending dose past its time is tagged missed`() {
        val overdue = dose(1L, scheduledAt = now.minusSeconds(3600))

        val state = widgetState(snapshot(overdue), now, zone)

        assertEquals(WidgetDoseTag.MISSED, state.doses.single().tag)
    }

    @Test
    fun `an existing today occurrence is not projected twice`() {
        val rule = rule(LocalTime.of(12, 0))
        val pending = dose(1L, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"))

        val state = widgetState(snapshot(pending, rules = listOf(rule)), now, zone)

        assertEquals(1, state.doses.size)
        assertEquals(pending.scheduledAt, state.doses.single().dueAt)
    }

    @Test
    fun `overdue pending rows sort ahead of today's projected rows`() {
        val overdue = dose(1L, scheduledAt = now.minusSeconds(3600), ruleId = 99L)
        val rule = rule(LocalTime.of(12, 0))

        val state = widgetState(snapshot(overdue, rules = listOf(rule)), now, zone)

        assertEquals(listOf(overdue.scheduledAt, Instant.parse("2026-12-13T12:00:00Z")), state.doses.map { it.dueAt })
        assertEquals(WidgetDoseTag.MISSED, state.doses[0].tag)
    }

    @Test
    fun `the label is fixed date plus time, not relative to today`() {
        val label =
            widgetTimeLabel(
                dueAt = Instant.parse("2026-12-18T07:00:00Z"),
                timeFormat = TimeFormat(is24Hour = true, locale = Locale.US),
                zone = ZoneId.of("UTC"),
            )

        assertEquals("Dec 18, 2026 07:00", label)
    }

    @Test
    fun `an unknown pill keeps a null name for the widget to label`() {
        val state = widgetState(snapshot(dose(1L, pillId = 9L)), now, zone)

        assertNull(state.doses.single().pillName)
    }
}
