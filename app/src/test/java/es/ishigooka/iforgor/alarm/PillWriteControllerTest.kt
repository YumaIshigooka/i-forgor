package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.PillEdit
import es.ishigooka.iforgor.domain.RingStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class PillWriteControllerTest {
    private class FakeWriter(
        private val saveOutcome: WriteOutcome,
        private val deleteOutcome: WriteOutcome = WriteOutcome.Saved(0L),
    ) : ScheduleWriter {
        var saves = 0
        var deletes = 0
        var deleteHistory: Boolean? = null

        override suspend fun savePill(edit: PillEdit): WriteOutcome {
            saves++
            return saveOutcome
        }

        override suspend fun deletePill(
            pillId: Long,
            deleteHistory: Boolean,
        ): WriteOutcome {
            deletes++
            this.deleteHistory = deleteHistory
            return deleteOutcome
        }
    }

    /** Unconfined runs the launched write inline, so the final state is observable. */
    private fun controller(writer: ScheduleWriter) = PillWriteController(writer, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun `a save publishes the committed id`() {
        val writer = FakeWriter(WriteOutcome.Saved(7L))
        val controller = controller(writer)

        controller.save(PillEdit(name = "Aspirin"))

        assertEquals(
            WriteState(kind = WriteKind.SAVE, outcome = WriteOutcome.Saved(7L)),
            controller.state.value,
        )
        assertEquals(1, writer.saves)
    }

    @Test
    fun `a failed save keeps the Failed outcome for the editor`() {
        val failure = IllegalStateException("disk")
        val controller = controller(FakeWriter(WriteOutcome.Failed(failure)))

        controller.save(PillEdit(name = "Aspirin"))

        assertEquals(
            WriteState(kind = WriteKind.SAVE, outcome = WriteOutcome.Failed(failure)),
            controller.state.value,
        )
    }

    @Test
    fun `a reconcile failure publishes saved-but-not-armed`() {
        val failure = IllegalStateException("alarms")
        val controller = controller(FakeWriter(WriteOutcome.SavedNotArmed(7L, failure)))

        controller.save(PillEdit(name = "Aspirin"))

        assertEquals(
            WriteState(kind = WriteKind.SAVE, outcome = WriteOutcome.SavedNotArmed(7L, failure)),
            controller.state.value,
        )
    }

    @Test
    fun `a delete forwards the history choice`() {
        val writer = FakeWriter(WriteOutcome.Saved(0L), deleteOutcome = WriteOutcome.Saved(7L))
        val controller = controller(writer)

        controller.delete(7L, deleteHistory = true)

        assertEquals(1, writer.deletes)
        assertEquals(true, writer.deleteHistory)
        assertEquals(
            WriteState(kind = WriteKind.DELETE, outcome = WriteOutcome.Saved(7L)),
            controller.state.value,
        )
    }

    @Test
    fun `consume drops a finished outcome`() {
        val controller = controller(FakeWriter(WriteOutcome.Saved(7L)))
        controller.save(PillEdit(name = "Aspirin"))

        controller.consume()

        assertEquals(WriteState(), controller.state.value)
    }

    @Test
    fun `presentation defaults stay aligned across the edit and stored pill`() {
        assertEquals(RingStyle.DEFAULT, PillEdit(name = "Aspirin").preferences.ringStyle)
        assertEquals(RingStyle.DEFAULT, Pill(name = "Aspirin").ringStyle)
    }
}
