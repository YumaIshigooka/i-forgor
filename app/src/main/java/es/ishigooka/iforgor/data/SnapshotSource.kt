package es.ishigooka.iforgor.data

import kotlinx.coroutines.flow.StateFlow

/**
 * The published snapshot plus what the widget needs to tell "not loaded yet"
 * apart from "loaded and empty". [PillsRepository] is the only implementation.
 */
interface SnapshotSource {
    val snapshot: StateFlow<Snapshot>

    /** True after the first successful read; a failed read leaves it unchanged. */
    val loaded: StateFlow<Boolean>

    fun current(): Snapshot

    suspend fun refresh()
}
