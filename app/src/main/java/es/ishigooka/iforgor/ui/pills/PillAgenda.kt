package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.ui.history.TodayRow
import es.ishigooka.iforgor.ui.history.historyView
import java.time.Instant
import java.time.ZoneId

/**
 * The main screen's daily agenda.
 *
 * [today] is every occurrence scheduled today, including taken, skipped and
 * missed rows, ordered chronologically by the existing Today read model.
 * [notDue] is one row per pill that has no occurrence today; these stay in the
 * main list rather than disappearing, but are visually separated.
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
    val rows =
        historyView(
            doses = snapshot.doses,
            pills = snapshot.pills.associateBy { it.id },
            today = today,
            now = now,
            rules = snapshot.rules,
            zone = zone,
            historyDays = 0,
        ).today
    val duePillIds = rows.mapNotNull { it.pillId }.toSet()
    val notDue = pillsOverview(snapshot, now, zone).pills.filter { it.pill.id !in duePillIds }
    return PillAgenda(today = rows, notDue = notDue, corruptRows = snapshot.corruptRows)
}
