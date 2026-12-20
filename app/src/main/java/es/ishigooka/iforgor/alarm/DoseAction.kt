package es.ishigooka.iforgor.alarm

import java.time.Instant

/** One action a row can ask the controller to perform. */
enum class DoseAction { TAKE, SKIP, SNOOZE }

/**
 * Where a row's action lands: an existing dose row, or an occurrence that the
 * runtime materializes first. The controller owns this translation so screens
 * only forward the action and target.
 */
sealed interface DoseTarget {
    data class Existing(
        val doseId: Long,
    ) : DoseTarget

    data class Scheduled(
        val ruleId: Long,
        val scheduledAt: Instant,
    ) : DoseTarget
}
