package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseTarget
import java.time.Instant

/**
 * One row in a day list: either a materialized dose or an occurrence projected
 * from an active rule, available for an early Taken/Skip in the app.
 */
data class DayRow(
    val pillId: Long,
    val pillLabel: PillLabel,
    val dueAt: Instant,
    val state: DayState,
    val late: Boolean,
    val actions: List<DoseAction>,
    val target: DoseTarget,
) {
    val key: String
        get() =
            when (val target = target) {
                is DoseTarget.Existing -> "dose-${target.doseId}"
                is DoseTarget.Scheduled -> "plan-${target.ruleId}-${target.scheduledAt.toEpochMilli()}"
            }
}
