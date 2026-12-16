package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.domain.UserActionDecision
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What the user can still do to a dose from the list. */
enum class DoseAction { TAKE, SKIP, SNOOZE }

data class DoseRow(
    val dose: Dose,
    val pillName: String?,
    /** A missed dose offers "Taken late" rather than "Taken". */
    val late: Boolean,
    val actions: List<DoseAction>,
)

/** One past day, with the number of empty days between it and the newer one. */
data class HistoryDay(
    val date: LocalDate,
    val rows: List<DoseRow>,
    val gapBefore: Int,
)

data class HistoryView(
    val today: List<DoseRow>,
    val days: List<HistoryDay>,
)

/**
 * The today/history read model.
 *
 * Pure: it asks [AlarmPolicy] which actions apply (P13, R4) and counts the
 * empty days between sections, so the screen only formats and forwards clicks.
 * The window is [historyDays] past days plus today.
 */
fun historyView(
    doses: List<Dose>,
    pills: Map<Long, Pill>,
    today: LocalDate,
    now: Instant,
    historyDays: Int = DEFAULT_HISTORY_DAYS,
): HistoryView {
    val from = today.minusDays(historyDays.toLong())
    val todayRows =
        doses
            .filter { it.localDate == today }
            .sortedWith(compareBy({ it.dueAt }, { it.id }))
            .map { doseRow(it, pills, now) }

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

private fun doseRow(
    dose: Dose,
    pills: Map<Long, Pill>,
    now: Instant,
): DoseRow =
    DoseRow(
        dose = dose,
        pillName = pills[dose.pillId]?.name,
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
