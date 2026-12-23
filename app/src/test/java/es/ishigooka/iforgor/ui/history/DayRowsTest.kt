package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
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

    private fun rule(enabled: Boolean = true) =
        AlarmRule(
            id = 1L,
            pillId = 1L,
            defaultTime = LocalTime.of(12, 0),
            enabled = enabled,
        )

    @Test
    fun `a future date projects active rules read-only`() {
        val date = today.plusDays(1)

        val rows =
            dayRows(
                date = date,
                doses = emptyList(),
                pills = mapOf(1L to pill()),
                today = today,
                now = now,
                rules = listOf(rule()),
                zone = zone,
            )

        assertEquals(1, rows.size)
        assertEquals(Instant.parse("2026-12-14T12:00:00Z"), rows.single().dueAt)
        assertEquals(DayState.UPCOMING, rows.single().state)
        assertTrue(rows.single().actions.isEmpty())
    }

    @Test
    fun `a past date never projects an occurrence`() {
        val rows =
            dayRows(
                date = today.minusDays(1),
                doses = emptyList(),
                pills = mapOf(1L to pill()),
                today = today,
                now = now,
                rules = listOf(rule()),
                zone = zone,
            )

        assertTrue(rows.isEmpty())
    }

    @Test
    fun `disabled rules and paused pills are not projected`() {
        val date = today.plusDays(1)

        val noRule =
            dayRows(
                date = date,
                doses = emptyList(),
                pills = mapOf(1L to pill()),
                today = today,
                now = now,
                rules = listOf(rule(enabled = false)),
                zone = zone,
            )
        val paused =
            dayRows(
                date = date,
                doses = emptyList(),
                pills = mapOf(1L to pill(active = false)),
                today = today,
                now = now,
                rules = listOf(rule()),
                zone = zone,
            )

        assertTrue(noRule.isEmpty())
        assertTrue(paused.isEmpty())
    }

    @Test
    fun `materialized future rows are read-only too`() {
        val date = today.plusDays(1)
        val dose =
            Dose(
                id = 1L,
                ruleId = 1L,
                pillId = 1L,
                localDate = date,
                scheduledAt = date.atTime(9, 0).atZone(zone).toInstant(),
            )

        val rows =
            dayRows(
                date = date,
                doses = listOf(dose),
                pills = mapOf(1L to pill()),
                today = today,
                now = now,
                rules = listOf(rule()),
                zone = zone,
            )

        assertEquals(1, rows.size)
        assertTrue(rows.single().actions.isEmpty())
    }
}
