package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.CourseWindow
import es.ishigooka.iforgor.domain.courseWindow
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * The reminder as the row must describe it: the default time, the custom days
 * in week order, and the course window.
 *
 * Pure, so the "every day + overrides" claim is testable rather than living in
 * a composable's joinToString.
 */
data class ReminderSummary(
    val defaultTime: LocalTime,
    val overrides: List<Pair<DayOfWeek, LocalTime>>,
    val window: CourseWindow,
)

fun reminderSummary(rule: AlarmRule): ReminderSummary =
    ReminderSummary(
        defaultTime = rule.defaultTime,
        overrides =
            rule.overrides.entries
                .sortedBy { it.key.value }
                .map { it.key to it.value },
        window = rule.courseWindow,
    )
