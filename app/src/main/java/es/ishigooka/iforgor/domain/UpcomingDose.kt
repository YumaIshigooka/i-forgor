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
) {
    val projected: Boolean
        get() = doseId == null
}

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
    val dosesByRuleDate = doses.associateBy { it.ruleId to it.localDate }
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
                nextProjection(
                    rule,
                    pillsById[rule.pillId]?.name,
                    after = now,
                    zone = zone,
                    dosesByRuleDate = dosesByRuleDate,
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

private fun nextProjection(
    rule: AlarmRule,
    pillName: String?,
    after: Instant,
    zone: ZoneId,
    dosesByRuleDate: Map<Pair<Long, LocalDate>, Dose>,
): UpcomingDose? {
    var cursor = after
    repeat(MAX_PROJECTION_SKIPS) {
        val occurrence = Schedule.nextOccurrence(rule, cursor, zone) ?: return null
        val date = occurrence.atZone(zone).toLocalDate()
        when (dosesByRuleDate[rule.id to date]?.status) {
            DoseStatus.TAKEN, DoseStatus.SKIPPED -> cursor = occurrence
            DoseStatus.PENDING, DoseStatus.MISSED -> return null
            null ->
                return UpcomingDose(
                    ruleId = rule.id,
                    pillId = rule.pillId,
                    pillName = pillName,
                    localDate = date,
                    scheduledAt = occurrence,
                    dueAt = occurrence,
                )
        }
    }
    return null
}

/**
 * Enough terminal dates to skip before considering a rule exhausted. A user
 * would need to have acted on this many future occurrences already.
 */
private const val MAX_PROJECTION_SKIPS: Int = 32
