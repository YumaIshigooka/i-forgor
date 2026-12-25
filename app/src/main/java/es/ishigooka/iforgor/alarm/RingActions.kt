package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/** The runtime surface the ring screen uses; implemented by [AlarmRuntime]. */
interface RingActions {
    suspend fun onAction(
        action: UserAction,
        doseIds: LongArray,
    ): Int

    suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome

    suspend fun onSnoozeUntil(
        doseIds: LongArray,
        until: Instant,
    ): SnoozeOutcome
}

/** Which ring button started the write; the ring presents each outcome by action. */
enum class RingActionKind { TAKE, SKIP, SNOOZE, SNOOZE_UNTIL }

/** The ring's view of the shared app-scoped ring write. */
sealed interface RingActionState {
    data object Idle : RingActionState

    data object Running : RingActionState

    data class Finished(
        val kind: RingActionKind,
        val outcome: DoseActionOutcome,
    ) : RingActionState
}

/**
 * The ring-facing half of the shared app-scoped dose-action seam.
 *
 * Writes run through [DoseActionRunner], so a rotation or teardown cannot
 * cancel the action after the user pressed; the list and ring also share one
 * single-flight. The ring only presents this state and closes on an applied
 * outcome.
 */
class RingActionController(
    private val runtime: RingActions,
    private val runner: DoseActionRunner,
) {
    private val _state = MutableStateFlow<RingActionState>(RingActionState.Idle)
    val state: StateFlow<RingActionState> = _state.asStateFlow()

    fun take(doseIds: LongArray) =
        execute(RingActionKind.TAKE) {
            runtime.onAction(UserAction.TAKEN, doseIds) > 0
        }

    fun skip(doseIds: LongArray) =
        execute(RingActionKind.SKIP) {
            runtime.onAction(UserAction.SKIPPED, doseIds) > 0
        }

    fun snooze(doseIds: LongArray) =
        execute(RingActionKind.SNOOZE) {
            runtime.onSnooze(doseIds).applied
        }

    fun snoozeUntil(
        doseIds: LongArray,
        until: Instant,
    ) = execute(RingActionKind.SNOOZE_UNTIL) {
        runtime.onSnoozeUntil(doseIds, until).applied
    }

    /** Drops a finished outcome once the ring has handled it. */
    fun consume() {
        if (_state.value !is RingActionState.Running) _state.value = RingActionState.Idle
    }

    /**
     * Drops a rejection or failure after the ring has presented it. Never
     * drops an applied outcome that is still closing the ring.
     */
    fun consumeError() {
        val state = _state.value
        if (state is RingActionState.Finished && state.outcome != DoseActionOutcome.Applied) {
            _state.value = RingActionState.Idle
        }
    }

    private fun execute(
        kind: RingActionKind,
        action: suspend () -> Boolean,
    ) {
        runner.submit(
            onStarted = { _state.value = RingActionState.Running },
            write = action,
            onOutcome = { outcome -> _state.value = RingActionState.Finished(kind, outcome) },
        )
    }
}
