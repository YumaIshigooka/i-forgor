package es.ishigooka.iforgor.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A rule plus the local date and instant it is expected to fire. */
data class Occurrence(
    val rule: AlarmRule,
    val localDate: LocalDate,
    val scheduledAt: Instant,
)

/**
 * A `PENDING` dose whose rule still exists but whose occurrence moved in the
 * current zone (a timezone change). The runtime should update the row's
 * `scheduled_at` to [scheduledAt]; snooze/count state is preserved.
 */
data class RescheduledDose(
    val dose: Dose,
    val scheduledAt: Instant,
)

/** Doses that ring together because they share [scheduledAt] (R3). */
data class RingGroup(
    val scheduledAt: Instant,
    val doses: List<Dose>,
) {
    init {
        require(doses.isNotEmpty()) { "a ring group cannot be empty" }
        require(doses.all { it.scheduledAt == scheduledAt }) {
            "all ring-group doses must share scheduledAt"
        }
    }
}

/** Alarms the runtime should (re-)arm after evaluating. */
data class Rearm(
    val next: List<Occurrence> = emptyList(),
    val snoozes: List<Dose> = emptyList(),
)

/**
 * The result of one [AlarmPolicy.evaluate] pass.
 *
 * - [ring]: the ringable subset of the newest due instant, as one group.
 * - [missed]: valid doses that must transition to `MISSED` (superseded or
 *   beyond grace). Existing `MISSED` rows are never listed.
 * - [stale]: `PENDING` doses whose rule is gone, disabled or outside its date
 *   window. They never ring and are not missed; the runtime should delete them.
 *   A user schedule edit is handled by the repository (it deletes the rule's
 *   `PENDING` rows), so it does not need a policy signal.
 * - [rescheduled]: `PENDING` doses whose rule still exists but whose
 *   occurrence moved (timezone change). They are evaluated at the new
 *   instant; the runtime should update `scheduled_at`.
 * - [rearm]: next occurrences and future snooze alarms. `rescheduled` is a
 *   data update, not an alarm; if it shares an instant with `rearm.next`, the
 *   occurrence is the same and must be armed once.
 */
data class AlarmPlan(
    val ring: RingGroup?,
    val missed: List<Dose>,
    val stale: List<Dose>,
    val rescheduled: List<RescheduledDose>,
    val rearm: Rearm,
)

sealed interface TimeoutDecision {
    /**
     * @property observedAutoSnoozeCount the count the caller observed; pass it
     * to the repository's compare-and-set.
     * @property newAutoSnoozeCount the count to persist after the snooze.
     */
    data class AutoSnooze(
        val until: Instant,
        val observedAutoSnoozeCount: Int,
        val newAutoSnoozeCount: Int,
    ) : TimeoutDecision

    data class Miss(
        val dose: Dose,
    ) : TimeoutDecision

    data object Ignored : TimeoutDecision
}

sealed interface SnoozeDecision {
    data class Accepted(
        val until: Instant,
    ) : SnoozeDecision

    data object Rejected : SnoozeDecision
}

enum class UserAction { TAKEN, SKIPPED, DISMISS }

sealed interface UserActionDecision {
    data object Apply : UserActionDecision

    data object Ignore : UserActionDecision
}

/**
 * Pure alarm/snooze decisions from `docs/alarm-policy.md`.
 *
 * No Android, no clock, no I/O: everything is a function of [now], [zone],
 * settings, rules and the current doses. Runtime code is responsible for
 * ensuring the due dose rows exist (via `PillsRepository.ensureDose`), for
 * applying [AlarmPlan.rescheduled] updates and [AlarmPlan.stale] deletions, and
 * for executing the ring/missed/re-arm actions.
 */
object AlarmPolicy {
    /**
     * Evaluates all doses at [now].
     *
     * Supersession (R2) is by `scheduledAt`: when a newer valid dose is due,
     * every older valid non-terminal dose becomes `MISSED`, even if the older
     * one is snoozed into the future. Stale doses are excluded from that
     * comparison.
     */
    fun evaluate(
        now: Instant,
        zone: ZoneId,
        settings: AlarmSettings,
        rules: List<AlarmRule>,
        doses: List<Dose>,
    ): AlarmPlan {
        val rulesById = rules.associateBy { it.id }
        val stale = mutableListOf<Dose>()
        val rescheduled = mutableListOf<RescheduledDose>()
        val active = mutableListOf<Dose>()

        for (dose in doses) {
            if (dose.status != DoseStatus.PENDING) continue
            val rule = rulesById[dose.ruleId]
            if (rule == null || !rule.enabled) {
                stale += dose
                continue
            }
            val expected = Schedule.occurrenceOn(rule, dose.localDate, zone)
            if (expected == null) {
                stale += dose
                continue
            }
            if (expected == dose.scheduledAt) {
                active += dose
                continue
            }
            // A normal dose that is already due must not jump into the future
            // when a zone move makes its local-date occurrence later than now.
            // The occurrence already happened (a live ring is still timing out
            // against it), so keep its due instant instead (G3, H8). A snoozed
            // dose is different: its snooze target, not scheduledAt, is due.
            val alreadyDue = dose.snoozedUntil == null && !dose.scheduledAt.isAfter(now)
            if (alreadyDue && expected.isAfter(now)) {
                active += dose
                continue
            }
            val updated = dose.copy(scheduledAt = expected)
            rescheduled += RescheduledDose(dose = dose, scheduledAt = expected)
            active += updated
        }

        val due = active.filter { it.scheduledAt <= now || it.dueAt <= now }
        val newest = due.maxOfOrNull { it.scheduledAt }
        val missed = mutableListOf<Dose>()

        val ring =
            if (newest == null) {
                null
            } else {
                missed += due.filter { it.scheduledAt < newest }
                val group = due.filter { it.scheduledAt == newest }
                val ringable =
                    group
                        .filter { isRingable(it, now, settings) }
                        .sortedBy { it.id }
                missed += group.filter { shouldMiss(it, now, settings) }
                if (ringable.isEmpty()) null else RingGroup(newest, ringable)
            }

        // A future, non-snoozed dose is itself the next alarm; a due or
        // snoozed dose is covered by the ring/snooze plan, so the next
        // occurrence must move past it.
        val coveredByRule =
            active
                .filter { it.scheduledAt <= now || it.snoozedUntil != null }
                .groupBy { it.ruleId }
        val next =
            rules
                .filter { it.enabled }
                .mapNotNull { rule ->
                    val coveredUntil =
                        coveredByRule[rule.id]
                            ?.maxOfOrNull { it.scheduledAt }
                            ?.let { maxOf(now, it) }
                            ?: now
                    Schedule.nextOccurrence(rule, coveredUntil, zone)?.let { instant ->
                        Occurrence(
                            rule = rule,
                            localDate = instant.atZone(zone).toLocalDate(),
                            scheduledAt = instant,
                        )
                    }
                }

        val missedIds = missed.map { it.id }.toSet()
        val snoozes =
            active.filter { dose ->
                dose.id !in missedIds && dose.snoozedUntil?.isAfter(now) == true
            }

        return AlarmPlan(
            ring = ring,
            missed = missed,
            stale = stale,
            rescheduled = rescheduled,
            rearm = Rearm(next = next, snoozes = snoozes),
        )
    }

    /** For a snoozed dose the user's chosen time wins over `scheduledAt`. */
    private fun isRingable(
        dose: Dose,
        now: Instant,
        settings: AlarmSettings,
    ): Boolean {
        if (dose.autoSnoozeCount > settings.autoSnoozeMax) return false
        val snoozedUntil = dose.snoozedUntil
        if (snoozedUntil != null) return !snoozedUntil.isAfter(now)
        val lateBy = Duration.between(dose.scheduledAt, now)
        return !lateBy.isNegative &&
            lateBy <= Duration.ofMinutes(settings.graceMinutes.toLong())
    }

    private fun shouldMiss(
        dose: Dose,
        now: Instant,
        settings: AlarmSettings,
    ): Boolean {
        if (dose.autoSnoozeCount > settings.autoSnoozeMax) return true
        if (dose.snoozedUntil != null) return false
        val lateBy = Duration.between(dose.scheduledAt, now)
        return lateBy > Duration.ofMinutes(settings.graceMinutes.toLong())
    }

    /**
     * Decides what a ring timeout does (R5).
     *
     * Delay is `autoSnoozeBaseMinutes * 2^autoSnoozeCount`, measured from
     * [now] (the timeout), not from `scheduledAt`. At
     * [AlarmSettings.autoSnoozeMax] the dose is missed instead of snoozed
     * again.
     *
     * Ignores a terminal dose, a dose whose `snoozedUntil` is still in the
     * future (a duplicate timeout), and a timeout that arrives before the
     * effective due time (`snoozedUntil` when snoozed, otherwise
     * `scheduledAt`).
     */
    fun onTimeout(
        dose: Dose,
        now: Instant,
        settings: AlarmSettings,
    ): TimeoutDecision {
        if (dose.status != DoseStatus.PENDING) return TimeoutDecision.Ignored
        if (dose.snoozedUntil?.isAfter(now) == true) return TimeoutDecision.Ignored
        if (now.isBefore(dose.dueAt)) return TimeoutDecision.Ignored
        if (dose.autoSnoozeCount >= settings.autoSnoozeMax) {
            return TimeoutDecision.Miss(dose)
        }
        val delayMinutes =
            settings.autoSnoozeBaseMinutes.toLong() *
                (1L shl dose.autoSnoozeCount)
        return TimeoutDecision.AutoSnooze(
            until = now.plus(Duration.ofMinutes(delayMinutes)),
            observedAutoSnoozeCount = dose.autoSnoozeCount,
            newAutoSnoozeCount = dose.autoSnoozeCount + 1,
        )
    }

    /**
     * Validates a manual snooze target (R4). No cap, no backoff; the
     * repository resets `autoSnoozeCount` when it applies
     * [SnoozeDecision.Accepted].
     *
     * Rejects a non-`PENDING` dose, a target that is not strictly after
     * [now], and a dose that has not reached its effective due time (the
     * manual snooze UI is ring-driven).
     */
    fun onManualSnooze(
        dose: Dose,
        until: Instant,
        now: Instant,
    ): SnoozeDecision {
        if (!canSnooze(dose, now)) return SnoozeDecision.Rejected
        if (!until.isAfter(now)) return SnoozeDecision.Rejected
        return SnoozeDecision.Accepted(until)
    }

    /**
     * Whether a manual snooze could be applied to [dose] at [now] (R4): only a
     * pending dose that is already due. Shared with the history read model so
     * the screen never offers an action the runtime would reject.
     */
    fun canSnooze(
        dose: Dose,
        now: Instant,
    ): Boolean = dose.status == DoseStatus.PENDING && !now.isBefore(dose.dueAt)

    /**
     * The first pending dose, across every pill, that becomes due after [now]
     * and at or before [target] (R2).
     *
     * The bound is inclusive: at exactly [target] the newer dose still
     * supersedes, so a snooze that lands on another dose's due time must warn.
     * A snoozed dose is compared by its [Dose.dueAt], not its original schedule.
     */
    fun supersedingDose(
        doses: List<Dose>,
        now: Instant,
        target: Instant,
    ): Dose? =
        doses
            .filter { it.status == DoseStatus.PENDING }
            .filter { it.dueAt.isAfter(now) && !it.dueAt.isAfter(target) }
            .minByOrNull { it.dueAt }

    /**
     * Validates a notification/ring-screen action (D3–D5).
     *
     * `PENDING` and `MISSED` may be taken or skipped; `TAKEN`/`SKIPPED` are
     * terminal. Dismissing a missed notification is a no-op and never
     * re-posts it.
     */
    fun onUserAction(
        dose: Dose,
        action: UserAction,
    ): UserActionDecision =
        when (action) {
            UserAction.TAKEN, UserAction.SKIPPED ->
                when (dose.status) {
                    DoseStatus.PENDING, DoseStatus.MISSED -> UserActionDecision.Apply
                    DoseStatus.TAKEN, DoseStatus.SKIPPED -> UserActionDecision.Ignore
                }

            UserAction.DISMISS -> UserActionDecision.Ignore
        }
}
