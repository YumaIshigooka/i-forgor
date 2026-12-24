package es.ishigooka.iforgor.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Resolves rule occurrences against the dose rows once for Today, the calendar,
 * the widget, the pill overview and the alarm planner.
 *
 * A rule occurrence is identified by its rule and local date; that is the
 * database's uniqueness rule too. A row with the same identity is [PENDING]
 * (not yet resolved), [TAKEN]/[SKIPPED] (resolved), or [MISSED] (terminal and
 * late-actionable). Only PENDING rows ring and are covered by an active alarm.
 */
class OccurrenceResolver(
    doses: List<Dose>,
    private val zone: ZoneId,
) {
    private val byRule = doses.groupBy { it.ruleId }
    private val byRuleDate = doses.associateBy { it.ruleId to it.localDate }

    /** The occurrence on [localDate] with its existing row, if the rule runs then. */
    fun on(
        rule: AlarmRule,
        localDate: LocalDate,
    ): ResolvedOccurrence? {
        val scheduledAt = Schedule.occurrenceOn(rule, localDate, zone) ?: return null
        return ResolvedOccurrence(
            occurrence = Occurrence(rule = rule, localDate = localDate, scheduledAt = scheduledAt),
            dose = byRuleDate[rule.id to localDate],
        )
    }

    /**
     * The first occurrence strictly after [after] without a terminal row.
     *
     * A PENDING row is returned because it still owns the occurrence; a
     * TAKEN, SKIPPED or MISSED row is already resolved and is skipped.
     */
    fun next(
        rule: AlarmRule,
        after: Instant,
    ): ResolvedOccurrence? {
        var cursor = after
        repeat(MAX_TERMINAL_SKIPS) {
            val scheduledAt = Schedule.nextOccurrence(rule, cursor, zone) ?: return null
            val localDate = scheduledAt.atZone(zone).toLocalDate()
            val dose = byRuleDate[rule.id to localDate]
            if (dose == null || dose.status == DoseStatus.PENDING) {
                return ResolvedOccurrence(
                    occurrence = Occurrence(rule = rule, localDate = localDate, scheduledAt = scheduledAt),
                    dose = dose,
                )
            }
            cursor = scheduledAt
        }
        return null
    }

    /**
     * Whether a row for [localDate] would duplicate a later live row.
     *
     * Rows at or after that date block catch-up, except a terminal row that is
     * itself a future occurrence in the current zone. Such a row is a later
     * slot the user already resolved; it must not hide an earlier missed dose.
     * A terminal row whose instant no longer matches the current zone's
     * occurrence (a boundary carry) still blocks, preserving G3.
     */
    fun blocksCatchUp(
        rule: AlarmRule,
        localDate: LocalDate,
        now: Instant,
    ): Boolean =
        byRule[rule.id].orEmpty().any { dose ->
            !dose.localDate.isBefore(localDate) &&
                !isResolvedFutureOccurrence(rule, dose, now)
        }

    private fun isResolvedFutureOccurrence(
        rule: AlarmRule,
        dose: Dose,
        now: Instant,
    ): Boolean =
        dose.status != DoseStatus.PENDING &&
            dose.scheduledAt.isAfter(now) &&
            Schedule.occurrenceOn(rule, dose.localDate, zone) == dose.scheduledAt

    private companion object {
        /**
         * Enough terminal dates to skip before treating a rule as exhausted. A
         * user would need to have resolved this many future occurrences already.
         */
        const val MAX_TERMINAL_SKIPS: Int = 32
    }
}
