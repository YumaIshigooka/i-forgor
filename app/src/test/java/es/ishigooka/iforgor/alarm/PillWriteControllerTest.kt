package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillEdit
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

        assertEquals(WriteState.Saved(WriteKind.SAVE, 7L), controller.state.value)
        assertEquals(1, writer.saves)
    }

    @Test
    fun `a failed save keeps the Failed outcome for the editor`() {
        val failure = IllegalStateException("disk")
        val controller = controller(FakeWriter(WriteOutcome.Failed(failure)))

        controller.save(PillEdit(name = "Aspirin"))

        assertEquals(WriteState.Failed(WriteKind.SAVE, failure), controller.state.value)
    }

    @Test
    fun `a reconcile failure publishes saved-but-not-armed`() {
        val failure = IllegalStateException("alarms")
        val controller = controller(FakeWriter(WriteOutcome.SavedNotArmed(7L, failure)))

        controller.save(PillEdit(name = "Aspirin"))

        assertEquals(WriteState.SavedNotArmed(WriteKind.SAVE, 7L), controller.state.value)
    }

    @Test
    fun `a delete forwards the history choice`() {
        val writer = FakeWriter(WriteOutcome.Saved(0L), deleteOutcome = WriteOutcome.Saved(7L))
        val controller = controller(writer)

        controller.delete(7L, deleteHistory = true)

        assertEquals(1, writer.deletes)
        assertEquals(true, writer.deleteHistory)
        assertEquals(WriteState.Saved(WriteKind.DELETE, 7L), controller.state.value)
    }

    @Test
    fun `consume drops a finished outcome`() {
        val controller = controller(FakeWriter(WriteOutcome.Saved(7L)))
        controller.save(PillEdit(name = "Aspirin"))

        controller.consume()

        assertEquals(WriteState.Idle, controller.state.value)
    }
}
