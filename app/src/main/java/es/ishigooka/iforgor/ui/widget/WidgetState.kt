package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.upcomingDoses
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import java.time.Instant
import java.time.ZoneId

data class WidgetDose(
    val doseId: Long?,
    val ruleId: Long,
    val scheduledAt: Instant,
    val pillName: String?,
    val dueAt: Instant,
    val late: Boolean = false,
    val takeEarly: Boolean = false,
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
 * It deliberately never says "Today": even with the once-daily refresh, an
 * update can be late, so the label stays absolute.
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
 * The next unresolved and upcoming doses for the widget, ordered by effective
 * due time. Overdue doses come first; today's missed doses and the remaining
 * schedule fill the rest. The list is capped because a home-screen cell is
 * small.
 */
fun widgetState(
    snapshot: Snapshot,
    now: Instant,
    zone: ZoneId,
    limit: Int = WIDGET_DOSE_LIMIT,
): WidgetState {
    val doses =
        upcomingDoses(
            pills = snapshot.pills,
            rules = snapshot.rules,
            doses = snapshot.doses,
            now = now,
            zone = zone,
        ).asSequence()
            .take(limit)
            .map { dose ->
                WidgetDose(
                    doseId = dose.doseId,
                    ruleId = dose.ruleId,
                    scheduledAt = dose.scheduledAt,
                    pillName = dose.pillName,
                    dueAt = dose.dueAt,
                    late = dose.status == DoseStatus.MISSED,
                    takeEarly = dose.doseId == null || dose.dueAt.isAfter(now),
                )
            }.toList()
    return WidgetState(doses = doses)
}

const val WIDGET_DOSE_LIMIT: Int = 2
