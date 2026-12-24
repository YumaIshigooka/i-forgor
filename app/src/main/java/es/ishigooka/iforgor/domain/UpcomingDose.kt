package es.ishigooka.iforgor.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** How long yesterday's missed rows remain in the widget after local midnight. */
const val WIDGET_MISSED_GRACE_HOURS: Long = 3

/**
 * One item in the upcoming read model.
 *
 * A [doseId] or [status] means an existing dose row; a null pair is an
 * occurrence projected from the schedule. Projections are not doses: they are
 * materialized only when the user acts on them or the alarm fires.
 */
data class UpcomingDose(
    val ruleId: Long,
    val pillId: Long,
    val pillName: String?,
    val localDate: LocalDate,
    val scheduledAt: Instant,
    val dueAt: Instant,
    val doseId: Long? = null,
    val status: DoseStatus? = null,
    val snoozed: Boolean = false,
)

/**
 * The widget's today window.
 *
 * It keeps today's unresolved rows and today's remaining schedule, plus the
 * previous day's unresolved/missed rows for [WIDGET_MISSED_GRACE_HOURS] after
 * local midnight. A snoozed row stays visible when its snooze target falls in
 * the window even when its original local date is older. The result is chronological by
 * effective due time, so missed and overdue rows sit at the top and a snoozed
 * row sits at its snooze target. TAKEN/SKIPPED rows and future-day projections
 * are omitted.
 */
fun upcomingDoses(
    pills: List<Pill>,
    rules: List<AlarmRule>,
    doses: List<Dose>,
    now: Instant,
    zone: ZoneId,
): List<UpcomingDose> {
    val today = now.atZone(zone).toLocalDate()
    val graceEnd =
        today
            .atStartOfDay(zone)
            .plus(WIDGET_MISSED_GRACE_HOURS, ChronoUnit.HOURS)
            .toInstant()
    val allowedDates =
        if (now.isBefore(graceEnd)) {
            setOf(today.minusDays(1), today)
        } else {
            setOf(today)
        }
    val pillsById = pills.associateBy { it.id }
    val resolver = OccurrenceResolver(doses, zone)
    val existing =
        doses
            .asSequence()
            .filter { dose ->
                when (dose.status) {
                    DoseStatus.PENDING ->
                        dose.localDate in allowedDates ||
                            (
                                dose.snoozedUntil != null &&
                                    dose.dueAt.atZone(zone).toLocalDate() in allowedDates
                            )
                    DoseStatus.MISSED -> dose.localDate in allowedDates
                    DoseStatus.TAKEN, DoseStatus.SKIPPED -> false
                }
            }.map { it.toUpcoming(pillsById[it.pillId]?.name) }
            .toList()
    val projected =
        rules
            .asSequence()
            .filter { rule -> rule.enabled && pillsById[rule.pillId]?.active == true }
            .mapNotNull { rule ->
                val resolved = resolver.next(rule, now) ?: return@mapNotNull null
                if (resolved.dose != null) return@mapNotNull null
                val occurrence = resolved.occurrence
                if (occurrence.localDate != today) return@mapNotNull null
                UpcomingDose(
                    ruleId = occurrence.rule.id,
                    pillId = occurrence.rule.pillId,
                    pillName = pillsById[occurrence.rule.pillId]?.name,
                    localDate = occurrence.localDate,
                    scheduledAt = occurrence.scheduledAt,
                    dueAt = occurrence.scheduledAt,
                )
            }.toList()
    return (existing + projected)
        .sortedWith(compareBy({ it.dueAt }, { it.scheduledAt }, { it.ruleId }))
}

private fun Dose.toUpcoming(pillName: String?): UpcomingDose =
    UpcomingDose(
        ruleId = ruleId,
        pillId = pillId,
        pillName = pillName,
        localDate = localDate,
        scheduledAt = scheduledAt,
        dueAt = dueAt,
        doseId = id,
        status = status,
        snoozed = snoozedUntil != null,
    )
