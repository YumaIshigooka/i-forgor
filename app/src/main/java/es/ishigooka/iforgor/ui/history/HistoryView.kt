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
import java.time.temporal.ChronoUnit

data class DoseRow(
    val dose: Dose,
    val pillLabel: PillLabel,
    /** A missed dose offers "Taken late" rather than "Taken". */
    val late: Boolean,
    val actions: List<DoseAction>,
)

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

/** One past day, with the number of empty days between it and the newer one. */
data class HistoryDay(
    val date: LocalDate,
    val rows: List<DoseRow>,
    val gapBefore: Int,
)

data class HistoryView(
    val today: List<DayRow>,
    val days: List<HistoryDay>,
)

/**
 * One day's rows.
 *
 * Materialized doses are always shown. Dates after [today] also project
 * occurrences for active rules; [today] projects only occurrences still in the
 * future, and past dates never project a row that was not stored (O3).
 */
fun dayRows(
    date: LocalDate,
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    today: LocalDate,
    now: Instant,
    rules: List<AlarmRule> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<DayRow> {
    val allowActions = !date.isAfter(today)
    val existing =
        doses
            .filter { it.localDate == date }
            .map { dayRow(it, pills, if (allowActions) actionsFor(it, now) else emptyList()) }
    val projected =
        if (date.isBefore(today)) {
            emptyList()
        } else {
            val resolver = OccurrenceResolver(doses, zone)
            rules
                .asSequence()
                .filter { rule -> rule.enabled && pills[rule.pillId]?.active == true }
                .mapNotNull { rule ->
                    val resolved = resolver.on(rule, date) ?: return@mapNotNull null
                    if (resolved.dose != null) return@mapNotNull null
                    val occurrence = resolved.occurrence
                    if (date == today && !occurrence.scheduledAt.isAfter(now)) {
                        return@mapNotNull null
                    }
                    DayRow(
                        pillId = occurrence.rule.pillId,
                        pillLabel = PillLabel.Named(pills.getValue(occurrence.rule.pillId).name),
                        dueAt = occurrence.scheduledAt,
                        state = DayState.UPCOMING,
                        late = false,
                        actions =
                            if (allowActions) {
                                listOf(DoseAction.TAKE, DoseAction.SKIP)
                            } else {
                                emptyList()
                            },
                        target = DoseTarget.Scheduled(occurrence.rule.id, occurrence.scheduledAt),
                    )
                }.toList()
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

/**
 * The day/history read model.
 *
 * Pure: it asks [AlarmPolicy] which actions apply (P13, R4) and counts the
 * empty days between sections, so the screen only formats and forwards clicks.
 * The window is [historyDays] past days plus today.
 *
 * Day rows include terminal doses for deleted pills; [pillLabel] uses their
 * archived name when available (P8). Callers that should show only current
 * pills must filter them out.
 */
fun historyView(
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    today: LocalDate,
    now: Instant,
    rules: List<AlarmRule> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
    historyDays: Int = DEFAULT_HISTORY_DAYS,
): HistoryView {
    val from = today.minusDays(historyDays.toLong())
    val todayRows = dayRows(today, doses, pills, today, now, rules, zone)

    val byDate =
        doses
            .filter { it.localDate in from..today.minusDays(1) }
            .groupBy { it.localDate }
    var newer = today
    val days =
        byDate.keys
            .sortedDescending()
            .map { date ->
                val rows =
                    byDate
                        .getValue(date)
                        .sortedWith(compareBy({ it.dueAt }, { it.id }))
                        .map { doseRow(it, pills, now) }
                val gap = ChronoUnit.DAYS.between(date, newer).toInt() - 1
                newer = date
                HistoryDay(date = date, rows = rows, gapBefore = gap)
            }
    return HistoryView(today = todayRows, days = days)
}

private fun dayRow(
    dose: Dose,
    pills: Map<Long, Pill>,
    actions: List<DoseAction>,
): DayRow =
    DayRow(
        pillId = dose.pillId,
        pillLabel = pillLabel(dose, pills),
        dueAt = dose.dueAt,
        state = dayStateOf(dose.status, dose.snoozedUntil),
        late = dose.status == DoseStatus.MISSED,
        actions = actions,
        target = DoseTarget.Existing(dose.id),
    )

private fun doseRow(
    dose: Dose,
    pills: Map<Long, Pill>,
    now: Instant,
): DoseRow =
    DoseRow(
        dose = dose,
        pillLabel = pillLabel(dose, pills),
        late = dose.status == DoseStatus.MISSED,
        actions = actionsFor(dose, now),
    )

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

const val DEFAULT_HISTORY_DAYS: Int = 30
