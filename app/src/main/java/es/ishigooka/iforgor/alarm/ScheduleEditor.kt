package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill

/** The one alarm-reconcile entry an editor calls after a schedule write. */
fun interface ScheduleReconciler {
    suspend fun onScheduleChanged()
}

/**
 * Owns the write-then-reconcile seam for schedule edits (R8).
 *
 * The repository save/delete is transactional and already removes a changed
 * rule's `PENDING` doses. This module makes sure the matching alarms are
 * re-armed or cancelled immediately instead of waiting for the next unrelated
 * runtime pass (an old alarm, a snooze, an action or a reboot).
 */
class ScheduleEditor(
    private val repository: PillsRepository,
    private val reconciler: ScheduleReconciler,
) {
    /** Saves the pill and its complete rule set, then reconciles alarms once. */
    suspend fun savePill(
        pill: Pill,
        rules: List<AlarmRule>,
    ): Long {
        val pillId = repository.savePill(pill, rules)
        reconciler.onScheduleChanged()
        return pillId
    }

    /** Deletes the pill (and its pending doses), then reconciles alarms once. */
    suspend fun deletePill(pillId: Long) {
        repository.deletePill(pillId)
        reconciler.onScheduleChanged()
    }
}
