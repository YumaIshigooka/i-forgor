package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** The runtime surface dose actions use; implemented by [AlarmRuntime]. */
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
 * The list-facing half of the shared app-scoped dose-action seam.
 *
 * Writes run through [DoseActionRunner], so a rotation cannot cancel a
 * take/skip/snooze between the action check and the write.
 */
class DoseActionController(
    private val runtime: DoseActionRuntime,
    private val runner: DoseActionRunner,
) {
    private val _state = MutableStateFlow<DoseActionState>(DoseActionState.Idle)
    val state: StateFlow<DoseActionState> = _state.asStateFlow()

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
        runner.submit(
            onStarted = { _state.value = DoseActionState.Running },
            write = action,
            onOutcome = { outcome ->
                _state.value =
                    when (outcome) {
                        DoseActionOutcome.Applied -> DoseActionState.Idle
                        DoseActionOutcome.Rejected -> DoseActionState.Rejected
                        is DoseActionOutcome.Failed -> DoseActionState.Failed(outcome.cause)
                    }
            },
        )
    }
}
