package es.ishigooka.iforgor.home

import es.ishigooka.iforgor.data.CalendarSource
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.DayRange
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.domain.SnapshotReadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class RepositoryHomeReadsTest {
    private class FakeSnapshots : SnapshotSource {
        val snapshots = MutableStateFlow(Snapshot())
        val states = MutableStateFlow(SnapshotReadState.Loading)
        var retries = 0

        override val snapshot: StateFlow<Snapshot> = snapshots

        override val readState: StateFlow<SnapshotReadState> = states

        override fun current(): Snapshot = snapshots.value

        override suspend fun refresh() = Unit

        override fun refreshDisplay(): Job =
            CoroutineScope(Dispatchers.Unconfined).launch {
                retries++
            }
    }

    private class FakeCalendar : CalendarSource {
        override val generation: StateFlow<Long> = MutableStateFlow(7L)
        var calls = 0

        override suspend fun dayRange(
            from: LocalDate,
            to: LocalDate,
        ): DayRange {
            calls++
            return DayRange(emptyList(), emptyList(), emptyList())
        }
    }

    @Test
    fun `forwards the read state, retry and calendar reads`() =
        runBlocking {
            val snapshots = FakeSnapshots()
            val calendar = FakeCalendar()
            val reads = RepositoryHomeReads(snapshots, calendar)

            reads.retry().join()
            reads.dayRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))

            assertEquals(1, snapshots.retries)
            assertEquals(1, calendar.calls)
            assertEquals(7L, reads.generation.value)
            assertEquals(snapshots.snapshots.value, reads.snapshot.value)
            assertEquals(SnapshotReadState.Loading, reads.readState.value)
        }
}
