package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.Dose
import java.time.LocalDate

/**
 * The on-demand dose-history seam.
 *
 * Reads the whole table for an inclusive local-date range, including terminal
 * history outside the bounded snapshot window. The calendar asks for history
 * rather than depending on the full repository.
 */
fun interface DoseHistory {
    suspend fun dosesBetween(
        from: LocalDate,
        to: LocalDate,
    ): List<Dose>
}
