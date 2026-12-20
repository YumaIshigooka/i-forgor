package es.ishigooka.iforgor.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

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
)

/**
 * The next unresolved and upcoming doses for a widget or day plan.
 *
 * Existing unresolved rows are overdue `PENDING` doses and today's `MISSED`
 * doses. Older missed doses remain in history, not here. Future occurrences
 * come from enabled rules of active pills, skipping dates that already have a
 * terminal row. The result is chronological, so overdue doses come first.
 */
fun upcomingDoses(
    pills: List<Pill>,
    rules: List<AlarmRule>,
    doses: List<Dose>,
    now: Instant,
    zone: ZoneId,
): List<UpcomingDose> {
    val today = now.atZone(zone).toLocalDate()
    val pillsById = pills.associateBy { it.id }
    val resolver = OccurrenceResolver(doses, zone)
    val existing =
        doses
            .asSequence()
            .filter {
                it.status == DoseStatus.PENDING ||
                    (it.status == DoseStatus.MISSED && it.localDate == today)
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
    )
