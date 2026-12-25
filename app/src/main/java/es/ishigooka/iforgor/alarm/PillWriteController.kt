package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.PillEdit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class WriteKind { SAVE, DELETE }

/**
 * What the app-scoped writer is doing, for any screen that started it.
 *
 * The write result stays a [WriteOutcome]; this wrapper only adds the
 * in-flight bit and the operation kind the editor needs. There is no third
 * outcome type between the writer and the screen.
 */
data class WriteState(
    val kind: WriteKind? = null,
    val running: Boolean = false,
    val outcome: WriteOutcome? = null,
)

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
    private val _state = MutableStateFlow(WriteState())
    val state: StateFlow<WriteState> = _state.asStateFlow()

    fun save(edit: PillEdit) = start(WriteKind.SAVE) { writer.savePill(edit) }

    fun delete(
        pillId: Long,
        deleteHistory: Boolean = false,
    ) = start(WriteKind.DELETE) { writer.deletePill(pillId, deleteHistory) }

    /** Drops a finished outcome once a screen has shown or handled it. */
    fun consume() {
        if (!_state.value.running) _state.value = WriteState()
    }

    private fun start(
        kind: WriteKind,
        write: suspend () -> WriteOutcome,
    ) {
        if (_state.value.running) return
        _state.value = WriteState(kind = kind, running = true)
        scope.launch {
            _state.value = WriteState(kind = kind, outcome = write())
        }
    }
}
