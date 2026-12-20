package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.ui.history.TodayRow
import es.ishigooka.iforgor.ui.history.historyView
import java.time.Instant
import java.time.ZoneId

/**
 * The main screen's daily agenda.
 *
 * [today] is every current-pill occurrence scheduled today, including taken,
 * skipped and missed rows, ordered chronologically by the Today read model.
 * Terminal rows for deleted pills are history, not Today, and are filtered out
 * here. [notDue] is the complement: one row per current pill that has no
 * occurrence today.
 */
data class PillAgenda(
    val today: List<TodayRow>,
    val notDue: List<PillOverview>,
    val corruptRows: Int,
)

fun pillAgenda(
    snapshot: Snapshot,
    now: Instant,
    zone: ZoneId,
): PillAgenda {
    val today = now.atZone(zone).toLocalDate()
    val pillsById = snapshot.pills.associateBy { it.id }
    val rows =
        historyView(
            doses = snapshot.doses,
            pills = pillsById,
            today = today,
            now = now,
            rules = snapshot.rules,
            zone = zone,
            historyDays = 0,
        ).today.filter { it.pillId in pillsById }
    val duePillIds = rows.map { it.pillId }.toSet()
    val notDue = pillsOverview(snapshot, now, zone).pills.filter { it.pill.id !in duePillIds }
    return PillAgenda(today = rows, notDue = notDue, corruptRows = snapshot.corruptRows)
}
