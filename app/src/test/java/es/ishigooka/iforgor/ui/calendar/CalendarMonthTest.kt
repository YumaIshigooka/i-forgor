package es.ishigooka.iforgor.ui.calendar

import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.history.DayIndex
import es.ishigooka.iforgor.ui.history.DayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

class CalendarMonthTest {
    private val grid = calendarGrid(YearMonth.of(2026, 12), Locale.UK)
    private val today: LocalDate = LocalDate.of(2026, 12, 13)
    private val now: Instant = Instant.parse("2026-12-13T10:00:00Z")
    private val zone: ZoneId = ZoneId.of("UTC")

    private fun dose(
        id: Long,
        pillId: Long,
        date: LocalDate,
        archivedPillName: String? = null,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        archivedPillName = archivedPillName,
        localDate = date,
        scheduledAt = date.atTime(9, 0).atZone(zone).toInstant(),
        status = DoseStatus.TAKEN,
        actedAt = date.atTime(9, 5).atZone(zone).toInstant(),
    )

    private fun statesOn(
        month: CalendarMonth,
        date: LocalDate,
    ): List<DayState> =
        month.weeks
            .flatten()
            .single { it.date == date }
            .states

    private fun monthFor(
        doses: List<Dose>,
        pills: Map<Long, Pill> = emptyMap(),
    ): CalendarMonth =
        calendarMonth(
            grid = grid,
            index = DayIndex(doses, pills, emptyList(), zone),
            today = today,
            now = now,
        )

    @Test
    fun `weeks have seven days and mark days outside the month`() {
        val month =
            monthFor(doses = emptyList())

        assertEquals(6, month.weeks.size)
        assertTrue(month.weeks.all { it.size == 7 })
        assertEquals(
            LocalDate.of(2026, 11, 30),
            month.weeks
                .first()
                .first()
                .date,
        )
        assertEquals(
            LocalDate.of(2027, 1, 10),
            month.weeks
                .last()
                .last()
                .date,
        )
        assertEquals(31, month.weeks.flatten().count { it.inMonth })
        assertFalse(
            month.weeks
                .first()
                .first()
                .inMonth,
        )
        assertTrue(
            month.weeks
                .flatten()
                .single { it.date == LocalDate.of(2026, 12, 1) }
                .inMonth,
        )
    }

    @Test
    fun `today keeps the current-pill-only agenda policy`() {
        val current = dose(1L, pillId = 1L, date = today)
        val deleted = dose(2L, pillId = 9L, date = today, archivedPillName = "Deleted")

        val month =
            monthFor(
                doses = listOf(current, deleted),
                pills = mapOf(1L to Pill(id = 1L, name = "Aspirin")),
            )

        assertEquals(listOf(DayState.TAKEN), statesOn(month, today))
    }

    @Test
    fun `past days show kept deleted-pill history`() {
        val yesterday = today.minusDays(1)
        val deleted = dose(2L, pillId = 9L, date = yesterday, archivedPillName = "Deleted")

        val month =
            monthFor(doses = listOf(deleted))

        assertEquals(listOf(DayState.TAKEN), statesOn(month, yesterday))
    }
}
