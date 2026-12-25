package es.ishigooka.iforgor.read

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill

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
