package es.ishigooka.iforgor.ui.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class CalendarGridTest {
    @Test
    fun `the grid is six consecutive weeks starting on the locale week start`() {
        val month = YearMonth.of(2026, 12)

        val us = calendarGrid(month, Locale.US)
        val uk = calendarGrid(month, Locale.UK)

        assertEquals(LocalDate.of(2026, 11, 29), us.start)
        assertEquals(LocalDate.of(2026, 11, 30), uk.start)
        assertEquals(DayOfWeek.SUNDAY, us.weekdays.first())
        assertEquals(DayOfWeek.MONDAY, uk.weekdays.first())
        assertEquals(7, uk.weekdays.size)
        assertEquals(42, us.dates.size)
        assertTrue(
            us.dates.zipWithNext().all { (first, second) -> second == first.plusDays(1) },
        )
        assertEquals(us.start.plusDays(41), us.end)
    }

    @Test
    fun `the week start overload matches the locale grid`() {
        val month = YearMonth.of(2026, 12)

        assertEquals(calendarGrid(month, Locale.UK), calendarGrid(month, DayOfWeek.MONDAY))
        assertEquals(calendarGrid(month, Locale.US), calendarGrid(month, DayOfWeek.SUNDAY))
        assertEquals(LocalDate.of(2026, 12, 1), calendarGrid(month, DayOfWeek.TUESDAY).start)
    }
}
