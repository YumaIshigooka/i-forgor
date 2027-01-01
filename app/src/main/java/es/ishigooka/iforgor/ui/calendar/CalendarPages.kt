package es.ishigooka.iforgor.ui.calendar

import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Maps the month pager's pages to months. [anchor] sits on the centre page,
 * with [COUNT] pages in all, so the pager can be swiped far in both directions.
 */
data class CalendarPages(
    val anchor: YearMonth,
) {
    fun monthAt(page: Int): YearMonth = anchor.plusMonths((page - CENTER).toLong())

    /** The page that shows [month], or null when it is outside the pager. */
    fun pageOf(month: YearMonth): Int? {
        val page = CENTER + ChronoUnit.MONTHS.between(anchor, month)
        return if (page in 0 until COUNT) page.toInt() else null
    }

    companion object {
        const val COUNT = 10_000
        const val CENTER = COUNT / 2
    }
}

/**
 * The grid for a month whose doses are not loaded: dates only, no status.
 * Shown for months beside the visible one while swiping, and while a month loads.
 */
fun previewMonth(grid: CalendarGrid): CalendarMonth =
    CalendarMonth(
        month = grid.month,
        weeks =
            grid.dates
                .map { date ->
                    CalendarDay(date = date, inMonth = YearMonth.from(date) == grid.month, states = emptyList())
                }.chunked(7),
    )
