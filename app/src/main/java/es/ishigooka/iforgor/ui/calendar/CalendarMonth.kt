package es.ishigooka.iforgor.ui.calendar

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.history.DayRow
import es.ishigooka.iforgor.ui.history.dayRows
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** One month of calendar cells; each week has seven days. */
data class CalendarMonth(
    val month: YearMonth,
    val weeks: List<List<CalendarDay>>,
)

/**
 * The rows for one calendar date.
 *
 * This is [dayRows] with the one calendar-specific rule: today keeps the main
 * agenda's current-pill-only policy, while kept deleted-pill history appears
 * on past days.
 */
fun calendarDayRows(
    date: LocalDate,
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    today: LocalDate,
    now: Instant,
    rules: List<AlarmRule> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<DayRow> =
    dayRows(date, doses, pills, today, now, rules, zone)
        .filter { date != today || it.pillId in pills }

/**
 * Build the month grid from the doses already loaded for [CalendarGrid.start]
 * through [CalendarGrid.end]. Future days are projected read-only; past days
 * never invent a row (O3).
 */
fun calendarMonth(
    grid: CalendarGrid,
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    today: LocalDate,
    now: Instant,
    rules: List<AlarmRule> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
): CalendarMonth {
    val days =
        grid.dates.map { date ->
            CalendarDay(
                date = date,
                inMonth = YearMonth.from(date) == grid.month,
                states =
                    calendarDayRows(date, doses, pills, today, now, rules, zone)
                        .map { it.state },
            )
        }
    return CalendarMonth(month = grid.month, weeks = days.chunked(7))
}
