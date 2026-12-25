package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.DayRange
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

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
