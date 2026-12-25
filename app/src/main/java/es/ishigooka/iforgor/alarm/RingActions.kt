package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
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
