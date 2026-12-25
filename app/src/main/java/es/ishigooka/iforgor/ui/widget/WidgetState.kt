package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.domain.upcomingDoses
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import java.time.Instant
import java.time.ZoneId

enum class WidgetDoseTag { UPCOMING, SNOOZED, MISSED }

data class WidgetDose(
    val pillName: String?,
    val dueAt: Instant,
    val tag: WidgetDoseTag,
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
 * It deliberately never says "Today": even with the day refresh, an update can
 * be late, so the label stays absolute.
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
 * The widget's read-only today window, ordered by effective due time.
 *
 * Missed rows are in the past and therefore come first; upcoming rows follow
 * in chronological order. The list is capped because a home-screen cell is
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
                    pillName = dose.pillName,
                    dueAt = dose.dueAt,
                    tag =
                        when {
                            dose.status == DoseStatus.MISSED -> WidgetDoseTag.MISSED
                            dose.snoozed -> WidgetDoseTag.SNOOZED
                            !dose.dueAt.isAfter(now) -> WidgetDoseTag.MISSED
                            else -> WidgetDoseTag.UPCOMING
                        },
                )
            }.toList()
    return WidgetState(doses = doses)
}

const val WIDGET_DOSE_LIMIT: Int = AlarmSettings.DEFAULT_WIDGET_MAX_ITEMS
