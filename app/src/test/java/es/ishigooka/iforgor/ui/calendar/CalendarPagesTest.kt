package es.ishigooka.iforgor.ui.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class CalendarPagesTest {
    private val anchor = YearMonth.of(2026, 12)
    private val pages = CalendarPages(anchor)

    @Test
    fun `the centre page is the anchor and neighbours cross the year boundary`() {
        assertEquals(anchor, pages.monthAt(CalendarPages.CENTER))
        assertEquals(YearMonth.of(2027, 1), pages.monthAt(CalendarPages.CENTER + 1))
        assertEquals(YearMonth.of(2026, 11), pages.monthAt(CalendarPages.CENTER - 1))
        assertEquals(CalendarPages.CENTER + 1, pages.pageOf(YearMonth.of(2027, 1)))
        assertEquals(CalendarPages.CENTER - 12, pages.pageOf(YearMonth.of(2025, 12)))
    }

    @Test
    fun `pageOf and monthAt round-trip at both ends of the pager`() {
        val first = 0
        val last = CalendarPages.COUNT - 1
        assertEquals(first, pages.pageOf(pages.monthAt(first)))
        assertEquals(last, pages.pageOf(pages.monthAt(last)))
    }

    @Test
    fun `months just outside the pager have no page`() {
        assertNull(pages.pageOf(pages.monthAt(0).minusMonths(1)))
        assertNull(pages.pageOf(pages.monthAt(CalendarPages.COUNT - 1).plusMonths(1)))
        assertNull(pages.pageOf(YearMonth.of(-999_999_999, 1)))
        assertNull(pages.pageOf(YearMonth.of(999_999_999, 12)))
    }

    @Test
    fun `the preview month has the grid dates, month membership and no status`() {
        val grid = calendarGrid(YearMonth.of(2024, 2), DayOfWeek.MONDAY)

        val preview = previewMonth(grid)

        assertEquals(6, preview.weeks.size)
        assertTrue(preview.weeks.all { it.size == 7 })
        val days = preview.weeks.flatten()
        assertEquals(grid.dates, days.map { it.date })
        assertTrue(days.none { it.hasDoses })
        assertEquals(29, days.count { it.inMonth })
        assertEquals(LocalDate.of(2024, 1, 29), days.first().date)
        assertEquals(false, days.first().inMonth)
    }
}
