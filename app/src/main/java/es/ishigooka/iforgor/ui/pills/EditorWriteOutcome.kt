package es.ishigooka.iforgor.ui.pills

import androidx.annotation.StringRes
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.WriteKind
import es.ishigooka.iforgor.alarm.WriteState

/**
 * One decision from one editor write state. The editor screen owns this
 * mapping; the form only renders the resulting busy/error/adopt props.
 */
sealed interface EditorWriteOutcome {
    data object Idle : EditorWriteOutcome

    data class Running(
        val kind: WriteKind,
    ) : EditorWriteOutcome

    data object Close : EditorWriteOutcome

    data class FormError(
        @StringRes val message: Int,
        val adoptId: Long? = null,
    ) : EditorWriteOutcome

    data class DeleteUnarmed(
        @StringRes val message: Int,
    ) : EditorWriteOutcome
}

fun editorWriteOutcome(state: WriteState): EditorWriteOutcome =
    when (state) {
        WriteState.Idle -> EditorWriteOutcome.Idle
        is WriteState.Running -> EditorWriteOutcome.Running(state.kind)
        is WriteState.Saved -> EditorWriteOutcome.Close
        is WriteState.SavedNotArmed ->
            when (state.kind) {
                WriteKind.SAVE ->
                    EditorWriteOutcome.FormError(
                        message = R.string.error_save_not_armed,
                        adoptId = state.pillId,
                    )

                WriteKind.DELETE ->
                    EditorWriteOutcome.DeleteUnarmed(
                        message = R.string.error_delete_not_armed,
                    )
            }

        is WriteState.Failed ->
            EditorWriteOutcome.FormError(
                message =
                    when (state.kind) {
                        WriteKind.SAVE -> R.string.error_save
                        WriteKind.DELETE -> R.string.error_delete
                    },
            )
    }
