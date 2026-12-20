package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.common.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `next doses are the earliest pending by effective due time`() {
        val later = dose(1L, scheduledAt = now.plusSeconds(3600))
        val earlier = dose(2L, scheduledAt = now.plusSeconds(60))

        val state = widgetState(snapshot(later, earlier), now, zone)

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

        val state = widgetState(snapshot(later, snoozed), now, zone)

        assertEquals(listOf(1L, 2L), state.doses.map { it.doseId })
    }

    @Test
    fun `terminal doses are ignored`() {
        val taken = dose(1L, status = DoseStatus.TAKEN)
        val pending = dose(2L)

        val state = widgetState(snapshot(taken, pending), now, zone)

        assertEquals(listOf(2L), state.doses.map { it.doseId })
    }

    @Test
    fun `at most two doses are shown`() {
        val state =
            widgetState(
                snapshot(dose(1L), dose(2L), dose(3L)),
                now,
                zone,
            )

        assertEquals(2, state.doses.size)
        assertEquals(listOf(1L, 2L), state.doses.map { it.doseId })
    }

    @Test
    fun `an empty snapshot has an empty state`() {
        val state = widgetState(Snapshot(), now, zone)

        assertEquals(emptyList<WidgetDose>(), state.doses)
    }

    @Test
    fun `a future rule is projected when no dose row exists`() {
        val rule = rule(LocalTime.of(12, 0))

        val state = widgetState(snapshot(rules = listOf(rule)), now, zone)

        val item = state.doses.single()
        assertNull(item.doseId)
        assertEquals(1L, item.ruleId)
        assertEquals(Instant.parse("2026-12-13T12:00:00Z"), item.dueAt)
        assertTrue(item.takeEarly)
    }

    @Test
    fun `a taken occurrence moves the projection to the next day`() {
        val rule = rule(LocalTime.of(9, 0))
        val taken = dose(1L, status = DoseStatus.TAKEN)

        val state = widgetState(snapshot(taken, rules = listOf(rule)), now, zone)

        assertEquals(Instant.parse("2026-12-14T09:00:00Z"), state.doses.single().dueAt)
    }

    @Test
    fun `a skipped occurrence is not shown and its next occurrence is take early`() {
        val rule = rule(LocalTime.of(12, 0))
        val skipped = dose(1L, status = DoseStatus.SKIPPED, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"))

        val state = widgetState(snapshot(skipped, rules = listOf(rule)), now, zone)

        val item = state.doses.single()
        assertNull(item.doseId)
        assertEquals(Instant.parse("2026-12-14T12:00:00Z"), item.dueAt)
        assertTrue(item.takeEarly)
    }

    @Test
    fun `a future pending row also offers take early`() {
        val rule = rule(LocalTime.of(12, 0))
        val pending = dose(1L, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"))

        val state = widgetState(snapshot(pending, rules = listOf(rule)), now, zone)

        assertTrue(state.doses.single().takeEarly)
    }

    @Test
    fun `missed doses are only retained for today`() {
        val todayMissed = dose(1L, status = DoseStatus.MISSED)
        val yesterdayMissed =
            dose(
                2L,
                status = DoseStatus.MISSED,
                localDate = today.minusDays(1),
            )

        val state = widgetState(snapshot(yesterdayMissed, todayMissed), now, zone)

        assertEquals(listOf(1L), state.doses.map { it.doseId })
        assertFalse(state.doses.single().takeEarly)
    }

    @Test
    fun `an existing pending occurrence is not projected twice`() {
        val rule = rule(LocalTime.of(12, 0))
        val pending = dose(1L, scheduledAt = Instant.parse("2026-12-13T12:00:00Z"))

        val state = widgetState(snapshot(pending, rules = listOf(rule)), now, zone)

        assertEquals(listOf(1L), state.doses.map { it.doseId })
    }

    @Test
    fun `overdue pending doses sort ahead of projected future ones`() {
        val overdue = dose(1L, scheduledAt = now.minusSeconds(3600), ruleId = 99L)
        val rule = rule(LocalTime.of(12, 0))

        val state = widgetState(snapshot(overdue, rules = listOf(rule)), now, zone)

        assertEquals(1L, state.doses[0].doseId)
        assertFalse(state.doses[0].takeEarly)
        assertNull(state.doses[1].doseId)
        assertTrue(state.doses[1].takeEarly)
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
