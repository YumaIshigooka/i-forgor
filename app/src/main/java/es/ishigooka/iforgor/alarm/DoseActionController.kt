package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

/** The outcome of one row action from the list. */
sealed interface DoseActionState {
    data object Idle : DoseActionState

    data object Running : DoseActionState

    /** The runtime refused it (terminal or no longer due). */
    data object Rejected : DoseActionState

    data class Failed(
        val cause: Throwable,
    ) : DoseActionState
}

/** The runtime surface the list actions use; implemented by [AlarmRuntime]. */
interface DoseActionRuntime {
    suspend fun onAction(
        action: UserAction,
        doseIds: LongArray,
    ): Int

    suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome

    suspend fun onScheduledAction(
        action: UserAction,
        ruleId: Long,
        scheduledAt: Instant,
    ): Int
}

/**
 * Runs per-dose actions in the application scope, so a rotation cannot cancel
 * a take/skip/snooze between the action check and the write.
 */
class DoseActionController(
    private val runtime: DoseActionRuntime,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<DoseActionState>(DoseActionState.Idle)
    val state: StateFlow<DoseActionState> = _state.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /**
     * Increments after every action attempt settles.
     *
     * Screens that derive reads outside the published snapshot (for example a
     * loaded history month) can use this to refresh without observing the
     * short-lived [DoseActionState.Running] state.
     */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun take(doseId: Long) =
        execute {
            runtime.onAction(UserAction.TAKEN, longArrayOf(doseId)) > 0
        }

    fun skip(doseId: Long) =
        execute {
            runtime.onAction(UserAction.SKIPPED, longArrayOf(doseId)) > 0
        }

    fun snooze(doseId: Long) = execute { runtime.onSnooze(longArrayOf(doseId)).applied }

    /** Routes a row action to the existing or scheduled runtime entry. */
    fun perform(
        action: DoseAction,
        target: DoseTarget,
    ) {
        when (target) {
            is DoseTarget.Existing ->
                when (action) {
                    DoseAction.TAKE -> take(target.doseId)
                    DoseAction.SKIP -> skip(target.doseId)
                    DoseAction.SNOOZE -> snooze(target.doseId)
                }

            is DoseTarget.Scheduled ->
                when (action) {
                    DoseAction.TAKE -> takeScheduled(target.ruleId, target.scheduledAt)
                    DoseAction.SKIP -> skipScheduled(target.ruleId, target.scheduledAt)
                    // Snooze is only offered for a materialized dose.
                    DoseAction.SNOOZE -> Unit
                }
        }
    }

    fun takeScheduled(
        ruleId: Long,
        scheduledAt: Instant,
    ) = execute {
        runtime.onScheduledAction(UserAction.TAKEN, ruleId, scheduledAt) > 0
    }

    fun skipScheduled(
        ruleId: Long,
        scheduledAt: Instant,
    ) = execute {
        runtime.onScheduledAction(UserAction.SKIPPED, ruleId, scheduledAt) > 0
    }

    fun consume() {
        if (_state.value !is DoseActionState.Running) _state.value = DoseActionState.Idle
    }

    private fun execute(action: suspend () -> Boolean) {
        if (_state.value is DoseActionState.Running) return
        _state.value = DoseActionState.Running
        scope.launch {
            _state.value =
                try {
                    if (action()) DoseActionState.Idle else DoseActionState.Rejected
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    DoseActionState.Failed(error)
                }
            _revision.update { it + 1 }
        }
    }
}
