package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.DoseStatus

/**
 * Keeps the missed-notification tray consistent with persisted dose rows.
 *
 * A missed notification is evidence of a row. The module keeps it only while
 * the full dose table still contains that id as `MISSED`, so an aged-out row
 * outside the snapshot keeps its notification (P13). Delete history and
 * process death therefore need no id transport: the next reconcile derives the
 * correct set.
 */
class NotificationLifetime(
    private val notifications: NotificationCenter,
    private val repository: PillsRepository,
) {
    suspend fun pruneMissed() {
        val active = notifications.activeMissedDoseIds()
        if (active.isNotEmpty()) {
            val stale = active.filter { id -> repository.dose(id)?.status != DoseStatus.MISSED }
            if (stale.isNotEmpty()) notifications.cancelMissed(stale.toLongArray())
        }
        notifications.pruneMissedGroup()
    }
}
