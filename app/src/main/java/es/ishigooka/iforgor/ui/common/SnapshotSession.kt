package es.ishigooka.iforgor.ui.common

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.data.SnapshotSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The read state of a snapshot-backed screen. */
enum class SnapshotReadState {
    Loading,
    Loaded,
    Failed,
}

/**
 * The single read path for a snapshot-backed screen.
 *
 * The session forwards the source's published [Snapshot] and owns the screen's
 * load state. It starts a read on creation only when the source has never
 * loaded, so navigating between loaded screens does not start another database
 * read. A failed read keeps the last snapshot and reports [Failed] until a
 * retry succeeds. At most one read runs at a time.
 */
class SnapshotSession(
    private val source: SnapshotSource,
    private val scope: CoroutineScope,
) {
    val snapshot: StateFlow<Snapshot> = source.snapshot

    private val _readState =
        MutableStateFlow(
            if (source.loaded.value) SnapshotReadState.Loaded else SnapshotReadState.Loading,
        )
    val readState: StateFlow<SnapshotReadState> = _readState.asStateFlow()

    private var read: Job? = null

    init {
        if (!source.loaded.value) refresh()
    }

    /** Retries the read. A read already in flight is not duplicated. */
    fun refresh() {
        if (read?.isActive == true) return
        _readState.value = SnapshotReadState.Loading
        read =
            scope.launch {
                try {
                    source.refresh()
                    _readState.value = SnapshotReadState.Loaded
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    _readState.value = SnapshotReadState.Failed
                }
            }
    }
}
