package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The outcome of one row action from the list. */
sealed interface DoseActionState {
    data object Idle : DoseActionState

    data object Running : DoseActionState

    data object Applied : DoseActionState

    /** The runtime refused it (terminal or no longer due). */
    data object Rejected : DoseActionState

    data class Failed(
        val cause: Throwable,
    ) : DoseActionState
}

/**
 * Runs per-dose actions in the application scope, so a rotation cannot cancel
 * a take/skip/snooze between the action check and the write.
 */
class DoseActionController(
    private val runtime: AlarmRuntime,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<DoseActionState>(DoseActionState.Idle)
    val state: StateFlow<DoseActionState> = _state.asStateFlow()

    fun take(doseId: Long) =
        run {
            runtime.onAction(UserAction.TAKEN, longArrayOf(doseId), fromRing = false) > 0
        }

    fun skip(doseId: Long) =
        run {
            runtime.onAction(UserAction.SKIPPED, longArrayOf(doseId), fromRing = false) > 0
        }

    fun snooze(doseId: Long) = run { runtime.onSnooze(longArrayOf(doseId)).applied }

    fun consume() {
        if (_state.value !is DoseActionState.Running) _state.value = DoseActionState.Idle
    }

    private fun run(action: suspend () -> Boolean) {
        if (_state.value is DoseActionState.Running) return
        _state.value = DoseActionState.Running
        scope.launch {
            _state.value =
                try {
                    if (action()) DoseActionState.Applied else DoseActionState.Rejected
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    DoseActionState.Failed(error)
                }
        }
    }
}
