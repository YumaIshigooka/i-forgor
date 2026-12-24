package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * The cohort needed to render any day in a date range.
 *
 * The repository reads the doses, pills and rules together, under its write
 * lock and in one read transaction, so a caller cannot combine rows from
 * different generations.
 */
data class DayRange(
    val doses: List<Dose>,
    val pills: List<Pill>,
    val rules: List<AlarmRule>,
)

/**
 * The calendar's read seam.
 *
 * [generation] advances after every successful repository write, including
 * rows outside the snapshot window, so views built from [dayRange] can
 * invalidate without depending on snapshot emissions.
 */
interface CalendarSource {
    val generation: StateFlow<Long>

    suspend fun dayRange(
        from: LocalDate,
        to: LocalDate,
    ): DayRange
}
