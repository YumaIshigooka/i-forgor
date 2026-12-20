package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.WriteKind
import es.ishigooka.iforgor.alarm.WriteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorWriteOutcomeTest {
    @Test
    fun `idle and running states stay in the form`() {
        assertEquals(EditorWriteOutcome.Idle, editorWriteOutcome(WriteState.Idle))
        assertEquals(
            EditorWriteOutcome.Running(WriteKind.SAVE),
            editorWriteOutcome(WriteState.Running(WriteKind.SAVE)),
        )
        assertEquals(
            EditorWriteOutcome.Running(WriteKind.DELETE),
            editorWriteOutcome(WriteState.Running(WriteKind.DELETE)),
        )
    }

    @Test
    fun `a saved pill or delete closes the editor`() {
        assertEquals(
            EditorWriteOutcome.Close,
            editorWriteOutcome(WriteState.Saved(WriteKind.SAVE, 7L)),
        )
        assertEquals(
            EditorWriteOutcome.Close,
            editorWriteOutcome(WriteState.Saved(WriteKind.DELETE, 7L)),
        )
    }

    @Test
    fun `a saved but unarmed save keeps the form and adopts the id`() {
        val outcome = editorWriteOutcome(WriteState.SavedNotArmed(WriteKind.SAVE, 7L))

        assertTrue(outcome is EditorWriteOutcome.FormError)
        outcome as EditorWriteOutcome.FormError
        assertEquals(R.string.error_save_not_armed, outcome.message)
        assertEquals(7L, outcome.adoptId)
    }

    @Test
    fun `a saved but unarmed delete is shown as an outcome, not a success`() {
        val outcome = editorWriteOutcome(WriteState.SavedNotArmed(WriteKind.DELETE, 7L))

        assertTrue(outcome is EditorWriteOutcome.DeleteUnarmed)
        assertEquals(
            R.string.error_delete_not_armed,
            (outcome as EditorWriteOutcome.DeleteUnarmed).message,
        )
    }

    @Test
    fun `failed saves and deletes keep the form with their own error`() {
        val save = editorWriteOutcome(WriteState.Failed(WriteKind.SAVE, IllegalStateException()))
        val delete = editorWriteOutcome(WriteState.Failed(WriteKind.DELETE, IllegalStateException()))

        assertEquals(R.string.error_save, (save as EditorWriteOutcome.FormError).message)
        assertEquals(R.string.error_delete, (delete as EditorWriteOutcome.FormError).message)
        assertEquals(null, save.adoptId)
        assertEquals(null, delete.adoptId)
    }
}
