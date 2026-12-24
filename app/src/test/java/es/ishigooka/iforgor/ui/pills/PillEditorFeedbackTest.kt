package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.WriteKind
import es.ishigooka.iforgor.alarm.WriteOutcome
import es.ishigooka.iforgor.alarm.WriteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PillEditorFeedbackTest {
    @Test
    fun `idle and running writes keep the form open`() {
        val idle = WriteState()
        val running = WriteState(kind = WriteKind.SAVE, running = true)

        assertNull(idle.formErrorMessage())
        assertNull(idle.adoptPillId())
        assertFalse(idle.isDeleteUnarmed())
        assertFalse(idle.closesEditor())
        assertFalse(running.closesEditor())
    }

    @Test
    fun `a saved pill or delete closes the editor`() {
        assertTrue(WriteState(kind = WriteKind.SAVE, outcome = WriteOutcome.Saved(7L)).closesEditor())
        assertTrue(WriteState(kind = WriteKind.DELETE, outcome = WriteOutcome.Saved(7L)).closesEditor())
    }

    @Test
    fun `a saved but unarmed save keeps the form and adopts the id`() {
        val state =
            WriteState(
                kind = WriteKind.SAVE,
                outcome = WriteOutcome.SavedNotArmed(7L, IllegalStateException("alarms")),
            )

        assertEquals(R.string.error_save_not_armed, state.formErrorMessage())
        assertEquals(7L, state.adoptPillId())
        assertFalse(state.isDeleteUnarmed())
        assertFalse(state.closesEditor())
    }

    @Test
    fun `a saved but unarmed delete is shown as an outcome, not a success`() {
        val state =
            WriteState(
                kind = WriteKind.DELETE,
                outcome = WriteOutcome.SavedNotArmed(7L, IllegalStateException("alarms")),
            )

        assertNull(state.formErrorMessage())
        assertNull(state.adoptPillId())
        assertTrue(state.isDeleteUnarmed())
        assertFalse(state.closesEditor())
    }

    @Test
    fun `failed saves and deletes keep the form with their own error`() {
        val save = WriteState(kind = WriteKind.SAVE, outcome = WriteOutcome.Failed(IllegalStateException()))
        val delete = WriteState(kind = WriteKind.DELETE, outcome = WriteOutcome.Failed(IllegalStateException()))

        assertEquals(R.string.error_save, save.formErrorMessage())
        assertEquals(R.string.error_delete, delete.formErrorMessage())
        assertNull(save.adoptPillId())
        assertNull(delete.adoptPillId())
        assertFalse(save.isDeleteUnarmed())
        assertFalse(delete.isDeleteUnarmed())
    }
}
