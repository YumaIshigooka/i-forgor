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

/** Doses that ring together because they share [scheduledAt] (R3). */
data class RingGroup(
    val scheduledAt: Instant,
    val doses: List<Dose>,
) {
    init {
        require(doses.isNotEmpty()) { "a ring group cannot be empty" }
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
 * - [ring]: the due doses that should ring now, as one group.
 * - [missed]: doses that must transition to `MISSED` (superseded or beyond
 *   grace). Only newly missed doses are listed; existing `MISSED` rows are not.
 * - [stale]: `PENDING` doses whose rule is gone/disabled or whose
 *   `scheduledAt` no longer matches the rule in the current zone. The runtime
 *   should delete or recreate them; they never ring and are not missed.
 * - [rearm]: next occurrences and future snooze alarms.
 */
data class AlarmPlan(
    val ring: RingGroup?,
    val missed: List<Dose>,
    val stale: List<Dose>,
    val rearm: Rearm,
)

sealed interface TimeoutDecision {
    data class AutoSnooze(val until: Instant, val attempt: Int) : TimeoutDecision

    data class Miss(val dose: Dose) : TimeoutDecision

    data object Ignored : TimeoutDecision
}

sealed interface SnoozeDecision {
    data class Accepted(
        val until: Instant,
        val resetAutoSnooze: Boolean = true,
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
 * ensuring the due dose rows exist (via `PillsRepository.ensureDose`) and for
 * executing the returned plan.
 */
object AlarmPolicy {

    /**
     * Evaluates all doses at [now].
     *
     * Supersession (R2) is by `scheduledAt`: when a newer dose is due, every
     * older non-terminal dose becomes `MISSED`, even if the older one is
     * snoozed into the future. Doses sharing `scheduledAt` form one ring group.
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
        val active = mutableListOf<Dose>()

        for (dose in doses) {
            if (dose.status != DoseStatus.PENDING) continue
            val rule = rulesById[dose.ruleId]
            if (rule == null || !rule.enabled) {
                stale += dose
                continue
            }
            val expected = Schedule.occurrenceOn(rule, dose.localDate, zone)
            if (expected == null || expected != dose.scheduledAt) {
                stale += dose
                continue
            }
            active += dose
        }

        val due = active.filter { it.scheduledAt <= now }
        val newest = due.maxOfOrNull { it.scheduledAt }
        val missed = mutableListOf<Dose>()

        val ring = if (newest == null) {
            null
        } else {
            missed += due.filter { it.scheduledAt < newest }
            val group = due.filter { it.scheduledAt == newest }
            val ringable = group.filter { isRingable(it, now, settings) }
            missed += group.filter { shouldMiss(it, now, settings) }
            if (ringable.isEmpty()) null else RingGroup(newest, ringable)
        }

        val next = rules
            .filter { it.enabled }
            .mapNotNull { rule ->
                Schedule.nextOccurrence(rule, now, zone)?.let { instant ->
                    Occurrence(
                        rule = rule,
                        localDate = instant.atZone(zone).toLocalDate(),
                        scheduledAt = instant,
                    )
                }
            }

        val missedIds = missed.map { it.id }.toSet()
        val snoozes = active.filter { dose ->
            dose.id !in missedIds && dose.snoozedUntil?.isAfter(now) == true
        }

        return AlarmPlan(
            ring = ring,
            missed = missed,
            stale = stale,
            rearm = Rearm(next = next, snoozes = snoozes),
        )
    }

    private fun isRingable(dose: Dose, now: Instant, settings: AlarmSettings): Boolean {
        if (dose.autoSnoozeCount > settings.autoSnoozeMax) return false
        val snoozedUntil = dose.snoozedUntil
        if (snoozedUntil != null) return !snoozedUntil.isAfter(now)
        val lateBy = Duration.between(dose.scheduledAt, now)
        return !lateBy.isNegative &&
            lateBy <= Duration.ofMinutes(settings.graceMinutes.toLong())
    }

    private fun shouldMiss(dose: Dose, now: Instant, settings: AlarmSettings): Boolean {
        if (dose.autoSnoozeCount > settings.autoSnoozeMax) return true
        if (dose.snoozedUntil != null) return false
        val lateBy = Duration.between(dose.scheduledAt, now)
        return lateBy > Duration.ofMinutes(settings.graceMinutes.toLong())
    }

    /**
     * Decides what a ring timeout does (R5).
     *
     * Delays are measured from [now] (the timeout), not from `scheduledAt`.
     * Counts 0..3 produce +10/+20/+40/+80; at [AlarmSettings.autoSnoozeMax]
     * the dose is missed instead of snoozed again.
     */
    fun onTimeout(
        dose: Dose,
        now: Instant,
        settings: AlarmSettings,
    ): TimeoutDecision {
        if (dose.status != DoseStatus.PENDING) return TimeoutDecision.Ignored
        if (dose.snoozedUntil?.isAfter(now) == true) return TimeoutDecision.Ignored
        if (now.isBefore(dose.scheduledAt)) return TimeoutDecision.Ignored
        if (dose.autoSnoozeCount >= settings.autoSnoozeMax) {
            return TimeoutDecision.Miss(dose)
        }
        val delayMinutes = settings.autoSnoozeBaseMinutes.toLong() *
            (1L shl dose.autoSnoozeCount)
        return TimeoutDecision.AutoSnooze(
            until = now.plus(Duration.ofMinutes(delayMinutes)),
            attempt = dose.autoSnoozeCount + 1,
        )
    }

    /**
     * Validates a manual snooze target (R4). No cap, no backoff; the repository
     * resets `autoSnoozeCount` when it applies an [SnoozeDecision.Accepted].
     */
    fun onManualSnooze(
        dose: Dose,
        until: Instant,
        now: Instant,
    ): SnoozeDecision {
        if (dose.status != DoseStatus.PENDING) return SnoozeDecision.Rejected
        if (!until.isAfter(now)) return SnoozeDecision.Rejected
        return SnoozeDecision.Accepted(until)
    }

    /**
     * Validates a notification/ring-screen action (D3–D5).
     *
     * `MISSED` may still be taken or skipped late; `TAKEN`/`SKIPPED` are
     * terminal. Dismissing a missed notification is a no-op and never
     * re-posts it.
     */
    fun onUserAction(dose: Dose, action: UserAction): UserActionDecision =
        when (action) {
            UserAction.TAKEN, UserAction.SKIPPED -> when (dose.status) {
                DoseStatus.PENDING, DoseStatus.MISSED -> UserActionDecision.Apply
                DoseStatus.TAKEN, DoseStatus.SKIPPED -> UserActionDecision.Ignore
            }

            UserAction.DISMISS -> UserActionDecision.Ignore
        }
}
