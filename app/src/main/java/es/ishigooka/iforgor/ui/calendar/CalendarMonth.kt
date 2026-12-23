package es.ishigooka.iforgor.ui.calendar

import es.ishigooka.iforgor.ui.history.DayIndex
import es.ishigooka.iforgor.ui.history.dayStates
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** One month of calendar cells; each week has seven days. */
data class CalendarMonth(
    val month: YearMonth,
    val weeks: List<List<CalendarDay>>,
)

/**
 * Build the month grid from a [DayIndex] over the doses already loaded for
 * [CalendarGrid.start] through [CalendarGrid.end]. Future days are projected
 * read-only; past days never invent a row (O3).
 */
fun calendarMonth(
    grid: CalendarGrid,
    index: DayIndex,
    today: LocalDate,
    now: Instant,
): CalendarMonth {
    val days =
        grid.dates.map { date ->
            CalendarDay(
                date = date,
                inMonth = YearMonth.from(date) == grid.month,
                states = dayStates(index, date, today, now),
            )
        }
    return CalendarMonth(month = grid.month, weeks = days.chunked(7))
}
