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

    data class Finished(
        val sessionId: String,
        val kind: RingActionKind,
        val outcome: DoseActionOutcome,
    ) : RingActionState
}

/** The finished outcome that belongs to this ring presentation, if any. */
fun RingActionState.finishedFor(sessionId: String): RingActionState.Finished? =
    (this as? RingActionState.Finished)?.takeIf { it.sessionId == sessionId }

/**
 * The ring-facing half of the shared app-scoped dose-action seam.
 *
 * Writes run through [DoseActionRunner], so a rotation or teardown cannot
 * cancel the action after the user pressed. The runner's [DoseActionRunner.busy]
 * is the one in-flight fact; the ring keeps only the finished outcome for its
 * own presentation session and presents it by action.
 */
class RingActionController(
    private val runtime: RingActions,
    private val runner: DoseActionRunner,
) {
    private val _state = MutableStateFlow<RingActionState>(RingActionState.Idle)
    val state: StateFlow<RingActionState> = _state.asStateFlow()

    val busy: StateFlow<Boolean> = runner.busy

    fun take(
        sessionId: String,
        doseIds: LongArray,
    ) = execute(sessionId, RingActionKind.TAKE) {
        runtime.onAction(UserAction.TAKEN, doseIds) > 0
    }

    fun skip(
        sessionId: String,
        doseIds: LongArray,
    ) = execute(sessionId, RingActionKind.SKIP) {
        runtime.onAction(UserAction.SKIPPED, doseIds) > 0
    }

    fun snooze(
        sessionId: String,
        doseIds: LongArray,
    ) = execute(sessionId, RingActionKind.SNOOZE) {
        runtime.onSnooze(doseIds).applied
    }

    fun snoozeUntil(
        sessionId: String,
        doseIds: LongArray,
        until: Instant,
    ) = execute(sessionId, RingActionKind.SNOOZE_UNTIL) {
        runtime.onSnoozeUntil(doseIds, until).applied
    }

    /** Starts a new ring presentation with no stale finished outcome. */
    fun startRing() {
        _state.value = RingActionState.Idle
    }

    /** Drops the finished outcome for this ring after the ring handled it. */
    fun consume(sessionId: String) {
        if ((_state.value as? RingActionState.Finished)?.sessionId == sessionId) {
            _state.value = RingActionState.Idle
        }
    }

    /**
     * Drops a rejection or failure for this ring after the ring presented it.
     * Never drops an applied outcome that is still closing the ring.
     */
    fun consumeError(sessionId: String) {
        val state = _state.value as? RingActionState.Finished ?: return
        if (state.sessionId == sessionId && state.outcome != DoseActionOutcome.Applied) {
            _state.value = RingActionState.Idle
        }
    }

    private fun execute(
        sessionId: String,
        kind: RingActionKind,
        action: suspend () -> Boolean,
    ) {
        if (runner.busy.value) return
        _state.value = RingActionState.Idle
        runner.submit(
            write = action,
            onOutcome = { outcome ->
                _state.value = RingActionState.Finished(sessionId, kind, outcome)
            },
        )
    }
}
