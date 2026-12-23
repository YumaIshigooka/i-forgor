package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillEdit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class WriteKind { SAVE, DELETE }

/** What the app-scoped writer is doing, for any screen that started it. */
sealed interface WriteState {
    data object Idle : WriteState

    data class Running(
        val kind: WriteKind,
    ) : WriteState

    data class Saved(
        val kind: WriteKind,
        val pillId: Long,
    ) : WriteState

    data class SavedNotArmed(
        val kind: WriteKind,
        val pillId: Long,
    ) : WriteState

    data class Failed(
        val kind: WriteKind,
        val cause: Throwable,
    ) : WriteState
}

/**
 * Runs schedule writes in the application scope.
 *
 * A write outlives the screen that requested it: Back or a rotation after the
 * commit still reconciles the alarms, and the editor can read the outcome when
 * it comes back. Not a ViewModel — it holds no screen state, only the write.
 */
class PillWriteController(
    private val writer: ScheduleWriter,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<WriteState>(WriteState.Idle)
    val state: StateFlow<WriteState> = _state.asStateFlow()

    fun save(edit: PillEdit) = start(WriteKind.SAVE) { writer.savePill(edit) }

    fun delete(
        pillId: Long,
        deleteHistory: Boolean = false,
    ) = start(WriteKind.DELETE) { writer.deletePill(pillId, deleteHistory) }

    /** Drops a finished outcome once a screen has shown or handled it. */
    fun consume() {
        if (_state.value !is WriteState.Running) _state.value = WriteState.Idle
    }

    private fun start(
        kind: WriteKind,
        write: suspend () -> WriteOutcome,
    ) {
        if (_state.value is WriteState.Running) return
        _state.value = WriteState.Running(kind)
        scope.launch {
            _state.value =
                when (val outcome = write()) {
                    is WriteOutcome.Saved -> WriteState.Saved(kind, outcome.pillId)
                    is WriteOutcome.SavedNotArmed -> WriteState.SavedNotArmed(kind, outcome.pillId)
                    is WriteOutcome.Failed -> WriteState.Failed(kind, outcome.cause)
                }
        }
    }
}
