package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseTarget
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.OccurrenceResolver
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.domain.UserActionDecision
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Precomputed inputs for day reads.
 *
 * A month read and the selected day built from it share one index, so doses
 * are grouped by date once and the occurrence resolver is constructed once.
 */
class DayIndex(
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    rules: List<AlarmRule>,
    zone: ZoneId,
) {
    internal val dosesByDate: Map<LocalDate, List<Dose>> = doses.groupBy { it.localDate }
    internal val pillsById: Map<Long, Pill> = pills
    internal val resolver: OccurrenceResolver = OccurrenceResolver(doses, zone)
    internal val activeRules: List<AlarmRule> =
        rules.filter { rule -> rule.enabled && pills[rule.pillId]?.active == true }
}

/**
 * The rows for one day.
 *
 * Today and future days show current pills only; past days keep stored history,
 * including terminal rows for deleted pills with their archived labels (P8).
 * Future days are read-only, while today and past days keep their actions.
 */
fun dayRows(
    index: DayIndex,
    date: LocalDate,
    today: LocalDate,
    now: Instant,
): List<DayRow> {
    val allowActions = !date.isAfter(today)
    return dayItems(index, date, today, now).map { item ->
        when (item) {
            is DayItem.Existing -> {
                val dose = item.dose
                DayRow(
                    pillId = dose.pillId,
                    pillLabel = pillLabel(dose, index.pillsById),
                    dueAt = item.dueAt,
                    state = item.state,
                    late = dose.status == DoseStatus.MISSED,
                    actions = if (allowActions) actionsFor(dose, now) else emptyList(),
                    target = item.target,
                )
            }

            is DayItem.Projected ->
                DayRow(
                    pillId = item.pillId,
                    pillLabel = PillLabel.Named(index.pillsById.getValue(item.pillId).name),
                    dueAt = item.dueAt,
                    state = item.state,
                    late = false,
                    actions =
                        if (allowActions) {
                            listOf(DoseAction.TAKE, DoseAction.SKIP)
                        } else {
                            emptyList()
                        },
                    target = item.target,
                )
        }
    }
}

/** The displayed states for one day, without building labels or actions. */
fun dayStates(
    index: DayIndex,
    date: LocalDate,
    today: LocalDate,
    now: Instant,
): List<DayState> = dayItems(index, date, today, now).map { it.state }

private fun dayItems(
    index: DayIndex,
    date: LocalDate,
    today: LocalDate,
    now: Instant,
): List<DayItem> {
    val currentOnly = !date.isBefore(today)
    val existing =
        index.dosesByDate[date]
            .orEmpty()
            .filter { !currentOnly || it.pillId in index.pillsById }
            .map { DayItem.Existing(it) }
    val projected =
        if (date.isBefore(today)) {
            emptyList()
        } else {
            index.activeRules
                .mapNotNull { rule ->
                    val resolved = index.resolver.on(rule, date) ?: return@mapNotNull null
                    if (resolved.dose != null) return@mapNotNull null
                    val occurrence = resolved.occurrence
                    if (date == today && !occurrence.scheduledAt.isAfter(now)) {
                        return@mapNotNull null
                    }
                    DayItem.Projected(
                        ruleId = occurrence.rule.id,
                        pillId = occurrence.rule.pillId,
                        scheduledAt = occurrence.scheduledAt,
                    )
                }
        }
    return (existing + projected)
        .sortedWith(
            compareBy(
                { it.dueAt },
                { (it.target as? DoseTarget.Existing)?.doseId ?: Long.MAX_VALUE },
                { (it.target as? DoseTarget.Scheduled)?.ruleId ?: Long.MAX_VALUE },
            ),
        )
}

private sealed interface DayItem {
    val pillId: Long
    val dueAt: Instant
    val state: DayState
    val target: DoseTarget

    data class Existing(
        val dose: Dose,
    ) : DayItem {
        override val pillId: Long
            get() = dose.pillId

        override val dueAt: Instant
            get() = dose.dueAt

        override val state: DayState
            get() = dayStateOf(dose.status, dose.snoozedUntil)

        override val target: DoseTarget
            get() = DoseTarget.Existing(dose.id)
    }

    data class Projected(
        val ruleId: Long,
        override val pillId: Long,
        val scheduledAt: Instant,
    ) : DayItem {
        override val dueAt: Instant
            get() = scheduledAt

        override val state: DayState
            get() = DayState.UPCOMING

        override val target: DoseTarget
            get() = DoseTarget.Scheduled(ruleId, scheduledAt)
    }
}

private fun actionsFor(
    dose: Dose,
    now: Instant,
): List<DoseAction> =
    buildList {
        if (AlarmPolicy.onUserAction(dose, UserAction.TAKEN) == UserActionDecision.Apply) {
            add(DoseAction.TAKE)
        }
        if (AlarmPolicy.onUserAction(dose, UserAction.SKIPPED) == UserActionDecision.Apply) {
            add(DoseAction.SKIP)
        }
        if (AlarmPolicy.canSnooze(dose, now)) add(DoseAction.SNOOZE)
    }
