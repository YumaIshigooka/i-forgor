package es.ishigooka.iforgor.ui.common

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.Pill
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotSessionTest {
    private class FakeSource(
        initial: Snapshot = Snapshot(),
        initiallyLoaded: Boolean = false,
    ) : SnapshotSource {
        val snapshots = MutableStateFlow(initial)
        val loadedState = MutableStateFlow(initiallyLoaded)
        var failure: Throwable? = null
        var reads = 0

        override val snapshot: StateFlow<Snapshot> = snapshots

        override val loaded: StateFlow<Boolean> = loadedState

        override fun current(): Snapshot = snapshots.value

        override suspend fun refresh() {
            reads++
            failure?.let { throw it }
            loadedState.value = true
        }
    }

    private suspend fun SnapshotSession.await(read: SnapshotReadState): SnapshotReadState =
        withTimeout(2_000) { readState.first { it == read } }

    @Test
    fun `a loaded source is observed without another read`() =
        runBlocking {
            val snapshot = Snapshot(pills = listOf(Pill(id = 1L, name = "Aspirin")))
            val source = FakeSource(initial = snapshot, initiallyLoaded = true)

            val session = SnapshotSession(source, CoroutineScope(Dispatchers.Unconfined))

            assertEquals(SnapshotReadState.Loaded, session.readState.value)
            assertEquals(snapshot, session.snapshot.value)
            assertEquals(0, source.reads)
        }

    @Test
    fun `an unloaded source loads on creation and exposes the snapshot`() =
        runBlocking {
            val snapshot = Snapshot(pills = listOf(Pill(id = 1L, name = "Aspirin")))
            val source = FakeSource(initial = snapshot)

            val session = SnapshotSession(source, CoroutineScope(Dispatchers.Unconfined))

            assertEquals(SnapshotReadState.Loaded, session.await(SnapshotReadState.Loaded))
            assertEquals(snapshot, session.snapshot.value)
            assertEquals(1, source.reads)
        }

    @Test
    fun `a failed read keeps the last snapshot and a retry recovers`() =
        runBlocking {
            val snapshot = Snapshot(pills = listOf(Pill(id = 1L, name = "Aspirin")))
            val source = FakeSource(initial = snapshot, initiallyLoaded = true)
            val session = SnapshotSession(source, CoroutineScope(Dispatchers.Unconfined))
            source.failure = IllegalStateException("disk")

            session.refresh()

            assertEquals(SnapshotReadState.Failed, session.await(SnapshotReadState.Failed))
            assertEquals(snapshot, session.snapshot.value)

            source.failure = null
            session.refresh()

            assertEquals(SnapshotReadState.Loaded, session.await(SnapshotReadState.Loaded))
            assertEquals(2, source.reads)
        }

    @Test
    fun `a retry during an in-flight read is ignored`() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            val source =
                object : SnapshotSource {
                    val snapshots = MutableStateFlow(Snapshot())
                    val loadedState = MutableStateFlow(false)
                    var reads = 0

                    override val snapshot: StateFlow<Snapshot> = snapshots

                    override val loaded: StateFlow<Boolean> = loadedState

                    override fun current(): Snapshot = snapshots.value

                    override suspend fun refresh() {
                        reads++
                        gate.await()
                        loadedState.value = true
                    }
                }
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val session = SnapshotSession(source, scope)

            assertEquals(1, source.reads)
            session.refresh()
            assertEquals(1, source.reads)

            gate.complete(Unit)

            session.await(SnapshotReadState.Loaded)
            scope.cancel()
        }
}
