package es.ishigooka.iforgor.ui.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.WeekFields
import java.util.Locale

private const val CALENDAR_GRID_DAYS = 42
private const val WEEKDAYS = 7

/** A fixed six-week grid, so month navigation never changes the calendar height. */
data class CalendarGrid(
    val month: YearMonth,
    val dates: List<LocalDate>,
    val weekdays: List<DayOfWeek>,
) {
    init {
        require(dates.size == CALENDAR_GRID_DAYS) {
            "a calendar grid has $CALENDAR_GRID_DAYS dates, not ${dates.size}"
        }
        require(weekdays.size == WEEKDAYS) {
            "a calendar grid has $WEEKDAYS weekdays, not ${weekdays.size}"
        }
        require(dates.first().dayOfWeek == weekdays.first()) {
            "the first date must fall on the first weekday"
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
): CalendarGrid = calendarGrid(month, WeekFields.of(locale).firstDayOfWeek)

/** The six-week grid for [month], starting on [weekStart]. */
fun calendarGrid(
    month: YearMonth,
    weekStart: DayOfWeek,
): CalendarGrid {
    val first = month.atDay(1)
    val offset = (first.dayOfWeek.value - weekStart.value + 7) % 7
    val start = first.minusDays(offset.toLong())
    val weekdays = List(WEEKDAYS) { DayOfWeek.of((weekStart.value - 1 + it) % 7 + 1) }
    return CalendarGrid(
        month = month,
        dates = List(CALENDAR_GRID_DAYS) { start.plusDays(it.toLong()) },
        weekdays = weekdays,
    )
}
