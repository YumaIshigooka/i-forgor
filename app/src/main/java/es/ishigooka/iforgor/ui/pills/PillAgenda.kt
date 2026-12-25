package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.ui.history.DayIndex
import es.ishigooka.iforgor.ui.history.DayRow
import es.ishigooka.iforgor.ui.history.dayRows
import java.time.Instant
import java.time.ZoneId

/**
 * The main screen's daily agenda.
 *
 * [today] is every current-pill occurrence scheduled today, including taken,
 * skipped and missed rows, ordered chronologically by the day read model.
 * The day read model excludes terminal rows for deleted pills from today.
 * [notDue] is the complement: one row per current pill that has no occurrence
 * today.
 */
data class PillAgenda(
    val today: List<DayRow>,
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
        dayRows(
            index = DayIndex(snapshot.doses, pillsById, snapshot.rules, zone),
            date = today,
            today = today,
            now = now,
        )
    val duePillIds = rows.map { it.pillId }.toSet()
    val notDue = pillsOverview(snapshot, now, zone).pills.filter { it.pill.id !in duePillIds }
    return PillAgenda(today = rows, notDue = notDue, corruptRows = snapshot.corruptRows)
}
