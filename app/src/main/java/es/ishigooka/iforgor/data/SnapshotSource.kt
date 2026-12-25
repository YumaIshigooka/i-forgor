package es.ishigooka.iforgor.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

/** The display read state of the published snapshot. */
enum class SnapshotReadState {
    Loading,
    Loaded,
    Failed,
}

/**
 * The published snapshot and the single display read that every reader
 * observes.
 *
 * [refresh] is the barrier read: it always performs a read after the caller's
 * last write and waits for it. [refreshDisplay] is the display read: it starts
 * one read at a time, and every caller of an in-flight read joins it. Both
 * update [readState]; a failed read keeps the last [Snapshot] and reports
 * [SnapshotReadState.Failed].
 *
 * [PillsRepository] is the only implementation.
 */
interface SnapshotSource {
    val snapshot: StateFlow<Snapshot>

    val readState: StateFlow<SnapshotReadState>

    fun current(): Snapshot

    /** Barrier read for callers that must observe rows committed before it. */
    suspend fun refresh()

    /**
     * Starts the shared display read, or returns the one already in flight.
     *
     * UI readers observe [readState] and ignore the returned job. A caller that
     * must wait for the result joins the job. The read runs in the source's
     * application scope, so one reader leaving the screen does not cancel it.
     */
    fun refreshDisplay(): Job
}
