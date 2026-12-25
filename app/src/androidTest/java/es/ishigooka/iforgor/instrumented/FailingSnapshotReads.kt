package es.ishigooka.iforgor.instrumented

import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.domain.SnapshotReadState
import es.ishigooka.iforgor.home.SnapshotReads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** A snapshot read model fixed in the failed state, for screen read-gate tests. */
internal class FailingSnapshotReads : SnapshotReads {
    private val snapshots = MutableStateFlow(Snapshot())
    private val states = MutableStateFlow(SnapshotReadState.Failed)
    var retries = 0

    override val snapshot: StateFlow<Snapshot> = snapshots

    override val readState: StateFlow<SnapshotReadState> = states

    override fun retry() =
        CoroutineScope(Dispatchers.Unconfined).launch {
            retries++
        }
}
