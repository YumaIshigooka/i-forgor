package es.ishigooka.iforgor.instrumented

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.data.SnapshotReadState
import es.ishigooka.iforgor.data.SnapshotSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A snapshot source fixed in the failed read state, for screen read-gate tests. */
internal class FailingSnapshotSource : SnapshotSource {
    private val snapshots = MutableStateFlow(Snapshot())
    private val states = MutableStateFlow(SnapshotReadState.Failed)
    var retries = 0

    override val snapshot: StateFlow<Snapshot> = snapshots

    override val readState: StateFlow<SnapshotReadState> = states

    override fun current(): Snapshot = snapshots.value

    override suspend fun refresh() = Unit

    override fun refreshDisplay() =
        CoroutineScope(Dispatchers.Unconfined).launch {
            retries++
        }
}
