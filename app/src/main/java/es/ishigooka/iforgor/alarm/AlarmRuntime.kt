package es.ishigooka.iforgor.alarm

import android.content.Context
import es.ishigooka.iforgor.data.EnsureDoseRequest
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.domain.TimeoutDecision
import es.ishigooka.iforgor.domain.UserAction
import java.time.Instant
import java.time.ZoneId

/** Executes [AlarmPolicy] plans against persistence, alarms, notifications and the ring service. */
class AlarmRuntime(
    private val context: Context,
    private val repository: PillsRepository,
    private val settings: SettingsStore,
    private val scheduler: AlarmScheduler,
    private val notifications: NotificationCenter,
) {
    suspend fun onBoot() {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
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
        evaluateAndApply(now)
    }

    suspend fun onAlarm(
        ruleId: Long,
        scheduledAt: Instant,
    ) {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val rule = repository.current().rules.firstOrNull { it.id == ruleId }
        if (rule == null) {
            repository.refresh()
            evaluateAndApply(now)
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
        evaluateAndApply(now)
    }

    suspend fun onSnoozeAlarm(doseId: Long) {
        repository.refresh()
        evaluateAndApply(Instant.now())
    }

    suspend fun onAction(
        action: UserAction,
        doseIds: LongArray,
    ) {
        when (action) {
            UserAction.TAKEN -> doseIds.forEach { repository.markTaken(it) }
            UserAction.SKIPPED -> doseIds.forEach { repository.markSkipped(it) }
            UserAction.DISMISS -> Unit
        }
        finishInteraction(doseIds)
    }

    suspend fun onSnooze(doseIds: LongArray) {
        val until =
            Instant
                .now()
                .plusSeconds(settings.settings.value.defaultSnoozeMinutes * 60L)
        doseIds.forEach { repository.snooze(it, until, auto = false) }
        finishInteraction(doseIds)
    }

    suspend fun onRingTimeout(doseIds: List<Long>) {
        val now = Instant.now()
        val snapshot = repository.current()
        val currentSettings = settings.settings.value
        val newlyMissed = mutableListOf<Dose>()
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
                    if (repository.markMissed(id)) newlyMissed += dose

                TimeoutDecision.Ignored -> Unit
            }
        }
        doseIds.forEach { scheduler.cancelSnooze(it) }
        if (newlyMissed.isNotEmpty()) {
            notifications.showMissedSummary(newlyMissed, snapshot.pills.associateBy { it.id })
        }
        notifications.cancelRing()
        RingService.stop(context)
        repository.refresh()
        evaluateAndApply(now)
    }

    private suspend fun finishInteraction(doseIds: LongArray) {
        doseIds.forEach { scheduler.cancelSnooze(it) }
        notifications.cancelRing()
        notifications.cancelMissed()
        RingService.stop(context)
        repository.refresh()
        evaluateAndApply(Instant.now())
    }

    private suspend fun evaluateAndApply(now: Instant) {
        val zone = ZoneId.systemDefault()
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

        plan.stale.forEach {
            repository.deletePendingDose(it.id)
            scheduler.cancelSnooze(it.id)
        }
        plan.rescheduled.forEach { repository.rescheduleDose(it.dose.id, it.scheduledAt) }
        if (plan.stale.isNotEmpty() || plan.rescheduled.isNotEmpty()) repository.refresh()

        val afterMoves = repository.current()
        val newlyMissed = mutableListOf<Dose>()
        plan.missed.forEach { dose ->
            if (repository.markMissed(dose.id)) newlyMissed += dose
        }
        if (newlyMissed.isNotEmpty()) {
            notifications.showMissedSummary(newlyMissed, afterMoves.pills.associateBy { it.id })
        }
        repository.refresh()

        plan.ring?.let { group ->
            // A background FGS start can be rejected on newer Android; the next
            // user-visible run will surface the missed state instead of crashing.
            runCatching { RingService.start(context, group.doses.map { it.id }.toLongArray()) }
        }

        val current = repository.current()
        scheduler.scheduleAll(current.rules)
        plan.rearm.snoozes.forEach { scheduler.scheduleSnooze(it) }
    }
}
