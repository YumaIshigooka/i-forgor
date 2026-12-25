package es.ishigooka.iforgor.data

import kotlinx.coroutines.flow.StateFlow

/**
 * The published snapshot plus what readers need to tell "not loaded yet"
 * apart from "loaded and empty". Screens coordinate the load state in their
 * read session; the widget and the alarm pipeline use the source directly.
 * [PillsRepository] is the only implementation.
 */
interface SnapshotSource {
    val snapshot: StateFlow<Snapshot>

    /** True after the first successful read; a failed read leaves it unchanged. */
    val loaded: StateFlow<Boolean>

    fun current(): Snapshot

    suspend fun refresh()
}
