package es.ishigooka.iforgor.alarm

import android.content.Context
import es.ishigooka.iforgor.data.EnsureDoseRequest
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.domain.TimeoutDecision
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.domain.UserActionDecision
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Executes [AlarmPolicy] plans against persistence, alarms, notifications and the ring service. */
class AlarmRuntime(
    private val context: Context,
    private val repository: PillsRepository,
    private val settings: SettingsStore,
    private val scheduler: AlarmScheduler,
    private val notifications: NotificationCenter,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    suspend fun onBoot(allowService: Boolean = true) {
        val now = Instant.now(clock)
        val zone = zoneProvider()
        repository.refresh()
        val snapshot = repository.current()
        val requests =
            snapshot.rules
                .filter { it.enabled }
                .mapNotNull { rule ->
                    Schedule.previousOccurrence(rule, now, zone)?.let { EnsureDoseRequest(rule, it) }
                }
        repository.ensureDoses(requests, zone)
        repository.refresh()
        evaluateAndApply(now, allowService, zone)
    }

    suspend fun onAlarm(
        ruleId: Long,
        scheduledAt: Instant,
    ) {
        val now = Instant.now(clock)
        val zone = zoneProvider()
        repository.refresh()
        val rule = repository.current().rules.firstOrNull { it.id == ruleId }
        if (rule == null) {
            evaluateAndApply(now, allowService = true, zone = zone)
            return
        }
        val expected = Schedule.occurrenceOn(rule, scheduledAt.atZone(zone).toLocalDate(), zone)
        if (expected != scheduledAt) {
            // A stale alarm from an edited rule or an old timezone must not
            // recreate the dose it was supposed to cancel.
            scheduler.scheduleAll(repository.current().rules)
            return
        }
        repository.ensureDose(rule, scheduledAt, zone)
        repository.refresh()
        evaluateAndApply(now, allowService = true, zone = zone)
    }

    suspend fun onSnoozeAlarm() {
        repository.refresh()
        evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
    }

    suspend fun onAction(
        action: UserAction,
        doseIds: LongArray,
        fromRing: Boolean,
    ) {
        repository.refresh()
        val doses = repository.current().doses.associateBy { it.id }
        when (action) {
            UserAction.TAKEN ->
                doseIds.forEach { id ->
                    if (doses[id]?.let { AlarmPolicy.onUserAction(it, action) } == UserActionDecision.Apply) {
                        repository.markTaken(id)
                    }
                }

            UserAction.SKIPPED ->
                doseIds.forEach { id ->
                    if (doses[id]?.let { AlarmPolicy.onUserAction(it, action) } == UserActionDecision.Apply) {
                        repository.markSkipped(id)
                    }
                }

            UserAction.DISMISS -> Unit
        }
        finishInteraction(doseIds, fromRing)
    }

    suspend fun onSnooze(doseIds: LongArray) {
        val now = Instant.now(clock)
        val until = now.plusSeconds(settings.settings.value.defaultSnoozeMinutes * 60L)
        repository.refresh()
        val doses = repository.current().doses.associateBy { it.id }
        doseIds.forEach { id ->
            val dose = doses[id] ?: return@forEach
            if (AlarmPolicy.onManualSnooze(
                    dose,
                    until,
                    Instant.now(clock),
                ) is es.ishigooka.iforgor.domain.SnoozeDecision.Accepted
            ) {
                repository.snooze(id, until, auto = false, now = now)
            }
        }
        finishInteraction(doseIds, fromRing = true)
    }

    suspend fun onRingTimeout(doseIds: List<Long>) {
        val now = Instant.now(clock)
        repository.refresh()
        val snapshot = repository.current()
        val currentSettings = settings.settings.value
        var missedAny = false
        doseIds.forEach { id ->
            val dose = snapshot.doses.firstOrNull { it.id == id } ?: return@forEach
            when (val decision = AlarmPolicy.onTimeout(dose, now, currentSettings)) {
                is TimeoutDecision.AutoSnooze ->
                    repository.snooze(
                        id,
                        decision.until,
                        auto = true,
                        expectedAutoSnoozeCount = decision.observedAutoSnoozeCount,
                        now = now,
                    )

                is TimeoutDecision.Miss ->
                    if (repository.markMissed(id)) missedAny = true

                TimeoutDecision.Ignored -> Unit
            }
        }
        doseIds.forEach { scheduler.cancelSnooze(it) }
        repository.refresh()
        if (missedAny) refreshMissedNotification()
        notifications.cancelRing()
        RingService.stop(context)
        evaluateAndApply(now, allowService = true, zone = zoneProvider())
    }

    private suspend fun finishInteraction(
        doseIds: LongArray,
        fromRing: Boolean,
    ) {
        doseIds.forEach { scheduler.cancelSnooze(it) }
        if (fromRing) {
            notifications.cancelRing()
            RingService.stop(context)
        }
        repository.refresh()
        if (!fromRing) refreshMissedNotification()
        evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
    }

    private suspend fun evaluateAndApply(
        now: Instant,
        allowService: Boolean,
        zone: ZoneId,
    ) {
        val snapshot = repository.current()
        val plan =
            AlarmPolicy.evaluate(
                now = now,
                zone = zone,
                settings = settings.settings.value,
                rules = snapshot.rules,
                doses = snapshot.doses,
                changedRuleIds = emptySet(),
            )

        // Never destructively clean rules while a corrupt row means a
        // missing rule may actually be a corrupt rule.
        if (snapshot.corruptRows == 0) {
            plan.stale.forEach {
                repository.deletePendingDose(it.id)
                scheduler.cancelSnooze(it.id)
            }
        }
        plan.rescheduled.forEach { repository.rescheduleDose(it.dose.id, it.scheduledAt) }
        if (plan.stale.isNotEmpty() || plan.rescheduled.isNotEmpty()) repository.refresh()

        plan.missed.forEach {
            repository.markMissed(it.id)
            scheduler.cancelSnooze(it.id)
        }
        repository.refresh()
        if (plan.missed.isNotEmpty()) refreshMissedNotification()

        val afterMissed = repository.current()
        if (plan.ring == null) notifications.cancelRing()
        plan.ring?.let { group ->
            if (allowService) {
                // A background FGS start can be rejected on newer Android; the
                // notification fallback is used instead of crashing.
                val started =
                    runCatching {
                        RingService.start(context, group.doses.map { it.id }.toLongArray())
                    }.isSuccess
                if (!started) {
                    notifications.showRingFallback(
                        doses = group.doses,
                        pills = afterMissed.pills.associateBy { it.id },
                        snoozeMinutes = settings.settings.value.defaultSnoozeMinutes,
                    )
                }
            } else {
                notifications.showRingFallback(
                    doses = group.doses,
                    pills = afterMissed.pills.associateBy { it.id },
                    snoozeMinutes = settings.settings.value.defaultSnoozeMinutes,
                )
            }
        }

        val current = repository.current()
        val nextRuleIds =
            plan.rearm.next
                .map { it.rule.id }
                .toSet()
        current.rules.forEach { if (it.id !in nextRuleIds) scheduler.cancel(it.id) }
        plan.rearm.next.forEach { scheduler.schedule(it.rule) }
        plan.rearm.snoozes.forEach { scheduler.scheduleSnooze(it) }
    }

    private suspend fun refreshMissedNotification() {
        val snapshot = repository.current()
        val missed = snapshot.doses.filter { it.status == DoseStatus.MISSED }
        if (missed.isEmpty()) {
            notifications.cancelMissed()
        } else {
            notifications.showMissedSummary(missed, snapshot.pills.associateBy { it.id })
        }
    }
}
