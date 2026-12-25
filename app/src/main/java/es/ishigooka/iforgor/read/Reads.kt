package es.ishigooka.iforgor.read

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/**
 * The reader-facing snapshot seam.
 *
 * The repository implements this directly. The display read is shared and
 * joinable; the barrier `current()` / `refresh()` operations stay on the
 * repository for the alarm pipeline and are not part of this interface.
 */
interface SnapshotReads {
    val snapshot: StateFlow<Snapshot>

    val readState: StateFlow<SnapshotReadState>

    /**
     * Starts the shared display read, or returns the one already in flight.
     * Readers that must wait can join the returned job.
     */
    fun retry(): Job
}

/** The reader-facing calendar seam. */
interface CalendarReads {
    val generation: StateFlow<Long>

    suspend fun dayRange(
        from: LocalDate,
        to: LocalDate,
    ): DayRange
}

/** The complete application read model for the home screen. */
interface HomeReads :
    SnapshotReads,
    CalendarReads
