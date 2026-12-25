package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.OccurrenceResolver
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import java.time.Instant
import java.time.ZoneId

/** What the next ring is for one pill, decided once for every surface. */
sealed interface PillStatus {
    /** The pill or every one of its rules is switched off. */
    data object Paused : PillStatus

    /** A pending dose is due, snoozed into the past, or inside its grace window. */
    data object DueNow : PillStatus

    data class Next(
        val at: Instant,
    ) : PillStatus

    data object None : PillStatus
}

data class PillOverview(
    val pill: Pill,
    val status: PillStatus,
)

data class PillsOverview(
    val pills: List<PillOverview>,
    val corruptRows: Int,
)

/**
 * The list's read model: one row per pill with a closed status.
 *
 * The "next ring" decision is made here, not in a composable: a snoozed
 * `PENDING` dose outranks the rule's next occurrence, a due dose is [PillStatus.DueNow],
 * and `now`/`zone` are explicit so the result is a pure function of its inputs.
 */
fun pillsOverview(
    snapshot: Snapshot,
    now: Instant,
    zone: ZoneId,
): PillsOverview {
    val rulesByPill = snapshot.rules.groupBy { it.pillId }
    val dosesByPill = snapshot.doses.groupBy { it.pillId }
    val resolver = OccurrenceResolver(snapshot.doses, zone)
    val pills =
        snapshot.pills
            .sortedBy { it.name.lowercase() }
            .map { pill ->
                PillOverview(
                    pill = pill,
                    status =
                        statusOf(
                            pill = pill,
                            rules = rulesByPill[pill.id].orEmpty(),
                            doses = dosesByPill[pill.id].orEmpty(),
                            now = now,
                            resolver = resolver,
                        ),
                )
            }
    return PillsOverview(pills = pills, corruptRows = snapshot.corruptRows)
}

private fun statusOf(
    pill: Pill,
    rules: List<AlarmRule>,
    doses: List<Dose>,
    now: Instant,
    resolver: OccurrenceResolver,
): PillStatus {
    val enabled = rules.filter { it.enabled }
    if (!pill.active || (rules.isNotEmpty() && enabled.isEmpty())) return PillStatus.Paused

    var due = false
    val candidates = mutableListOf<Instant>()
    for (dose in doses) {
        if (dose.status != DoseStatus.PENDING) continue
        val at = dose.snoozedUntil ?: dose.scheduledAt
        if (at.isAfter(now)) candidates += at else due = true
    }
    for (rule in enabled) {
        val resolved = resolver.next(rule, now) ?: continue
        if (resolved.dose == null) candidates += resolved.occurrence.scheduledAt
    }
    return when {
        due -> PillStatus.DueNow
        candidates.isEmpty() -> PillStatus.None
        else -> PillStatus.Next(candidates.min())
    }
}
