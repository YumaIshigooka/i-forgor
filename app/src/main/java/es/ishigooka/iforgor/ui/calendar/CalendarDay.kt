package es.ishigooka.iforgor.ui.calendar

import es.ishigooka.iforgor.ui.history.DayState
import java.time.LocalDate

/** One day in the month grid, with one state per displayed dose. */
data class CalendarDay(
    val date: LocalDate,
    val inMonth: Boolean,
    val states: List<DayState>,
) {
    val hasDoses: Boolean
        get() = states.isNotEmpty()
}
