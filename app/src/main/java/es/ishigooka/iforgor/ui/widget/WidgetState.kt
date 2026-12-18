package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import java.time.Instant
import java.time.ZoneId

data class WidgetDose(
    val doseId: Long,
    val pillName: String?,
    val dueAt: Instant,
)

data class WidgetState(
    val doses: List<WidgetDose> = emptyList(),
)

/** What the widget is allowed to say: loading, loaded data, or a failed read. */
sealed interface WidgetDisplay {
    data object Loading : WidgetDisplay

    data object Failed : WidgetDisplay

    data class Loaded(
        val state: WidgetState,
    ) : WidgetDisplay
}

/**
 * The one label format for a widget dose: always date + time, in the app's
 * canonical [TimeFormat] and an explicitly supplied zone.
 *
 * It deliberately never says "Today": that is relative to a clock the widget
 * does not tick, and `updatePeriodMillis=0` means nobody would refresh it at
 * midnight.
 */
fun widgetTimeLabel(
    dueAt: Instant,
    timeFormat: TimeFormat,
    zone: ZoneId,
): String {
    val local = dueAt.atZone(zone)
    return "${formatDate(local.toLocalDate(), timeFormat.locale)} ${timeFormat.format(local.toLocalTime())}"
}

/**
 * The next pending doses for the widget, ordered by effective due time.
 *
 * [Snapshot.doses] already holds every pending dose (retention never drops
 * them), so the widget never needs its own read or query. Terminal doses are
 * not shown; the list is capped because a home-screen cell is small.
 */
fun widgetState(
    snapshot: Snapshot,
    limit: Int = WIDGET_DOSE_LIMIT,
): WidgetState {
    val pills = snapshot.pills.associateBy { it.id }
    val doses =
        snapshot.doses
            .asSequence()
            .filter { it.status == DoseStatus.PENDING }
            .sortedWith(compareBy({ it.dueAt }, { it.id }))
            .take(limit)
            .map { dose ->
                WidgetDose(
                    doseId = dose.id,
                    pillName = pills[dose.pillId]?.name,
                    dueAt = dose.dueAt,
                )
            }.toList()
    return WidgetState(doses = doses)
}

const val WIDGET_DOSE_LIMIT: Int = 2
