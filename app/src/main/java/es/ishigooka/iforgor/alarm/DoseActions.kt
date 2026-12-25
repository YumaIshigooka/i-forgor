package es.ishigooka.iforgor.alarm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The typed result of one dose write started through [DoseActionRunner]. */
sealed interface DoseActionOutcome {
    data object Applied : DoseActionOutcome

    data object Rejected : DoseActionOutcome

    data class Failed(
        val cause: Throwable,
    ) : DoseActionOutcome
}

/**
 * The one app-scoped write seam for dose actions.
 *
 * The list and ring surfaces share one instance owned by the composition root.
 * It owns the observable in-flight fact: callers that cannot start a write see
 * [busy] and derive their button state from it instead of keeping a private
 * `Running` copy. The write runs in the application scope, so leaving or
 * rotating a screen cannot cancel it. The runtime answer and thrown failures
 * become a typed [DoseActionOutcome] here; surfaces only present their own
 * outcome.
 */
class DoseActionRunner(
    private val scope: CoroutineScope,
) {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /**
     * Starts a write when no dose write is in flight.
     *
     * Returns false without calling [onOutcome] when the gate is held; callers
     * expose [busy], so that state is visible rather than a silent drop.
     */
    fun submit(
        write: suspend () -> Boolean,
        onOutcome: (DoseActionOutcome) -> Unit,
    ): Boolean {
        if (!_busy.compareAndSet(false, true)) return false
        val job =
            scope.launch {
                val outcome =
                    try {
                        if (write()) DoseActionOutcome.Applied else DoseActionOutcome.Rejected
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        DoseActionOutcome.Failed(error)
                    }
                onOutcome(outcome)
            }
        job.invokeOnCompletion { _busy.value = false }
        return true
    }
}
