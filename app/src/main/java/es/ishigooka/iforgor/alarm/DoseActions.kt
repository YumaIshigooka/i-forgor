package es.ishigooka.iforgor.alarm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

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
 * The list and ring surfaces both submit through the same instance owned by the
 * composition root. It runs the write in the application scope after a
 * synchronous single-flight check, so leaving or rotating a screen cannot
 * cancel a write after the user pressed, and at most one dose write is in
 * flight at a time. The runtime answer and thrown failures become a typed
 * [DoseActionOutcome] here; surfaces only present it.
 */
class DoseActionRunner(
    private val scope: CoroutineScope,
) {
    private val inFlight = AtomicBoolean(false)

    fun submit(
        onStarted: () -> Unit,
        write: suspend () -> Boolean,
        onOutcome: (DoseActionOutcome) -> Unit,
    ) {
        if (!inFlight.compareAndSet(false, true)) return
        onStarted()
        scope.launch {
            try {
                onOutcome(
                    try {
                        if (write()) DoseActionOutcome.Applied else DoseActionOutcome.Rejected
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        DoseActionOutcome.Failed(error)
                    },
                )
            } finally {
                inFlight.set(false)
            }
        }
    }
}
