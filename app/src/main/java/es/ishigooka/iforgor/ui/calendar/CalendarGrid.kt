package es.ishigooka.iforgor.ui.calendar

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale

private const val CALENDAR_GRID_DAYS = 42

/** A fixed six-week grid, so month navigation never changes the calendar height. */
data class CalendarGrid(
    val month: YearMonth,
    val dates: List<LocalDate>,
) {
    init {
        require(dates.size == CALENDAR_GRID_DAYS) {
            "a calendar grid has $CALENDAR_GRID_DAYS dates, not ${dates.size}"
        }
    }

    val start: LocalDate
        get() = dates.first()

    val end: LocalDate
        get() = dates.last()
}

/** The six-week grid for [month], starting on the locale's first weekday. */
fun calendarGrid(
    month: YearMonth,
    locale: Locale = Locale.getDefault(),
): CalendarGrid {
    val first = month.atDay(1)
    val weekStart = WeekFields.of(locale).firstDayOfWeek
    val offset = (first.dayOfWeek.value - weekStart.value + 7) % 7
    val start = first.minusDays(offset.toLong())
    return CalendarGrid(month = month, dates = List(CALENDAR_GRID_DAYS) { start.plusDays(it.toLong()) })
}
