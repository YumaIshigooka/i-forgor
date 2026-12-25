package es.ishigooka.iforgor.home

import es.ishigooka.iforgor.data.CalendarSource
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.DayRange
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.domain.SnapshotReadState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/** The snapshot read the home, ring and widget surfaces consume. */
interface SnapshotReads {
    val snapshot: StateFlow<Snapshot>

    val readState: StateFlow<SnapshotReadState>

    /**
     * Starts the shared display read, or returns the one already in flight.
     * Readers that must wait can join the returned job.
     */
    fun retry(): Job
}

/** The calendar read the month and selected-day views consume. */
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

/**
 * Adapts the data read seams to the application read model.
 *
 * This is the one place the UI-facing read model crosses into data. The alarm
 * pipeline keeps its barrier `refresh()` on the repository; readers use
 * [retry] and observe [readState].
 */
class RepositoryHomeReads(
    private val snapshots: SnapshotSource,
    private val calendar: CalendarSource,
) : HomeReads {
    override val snapshot: StateFlow<Snapshot> = snapshots.snapshot

    override val readState: StateFlow<SnapshotReadState> = snapshots.readState

    override val generation: StateFlow<Long> = calendar.generation

    override fun retry(): Job = snapshots.refreshDisplay()

    override suspend fun dayRange(
        from: LocalDate,
        to: LocalDate,
    ): DayRange = calendar.dayRange(from, to)
}
