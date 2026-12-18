package es.ishigooka.iforgor.alarm

import android.content.Context
import es.ishigooka.iforgor.backup.BackupImportOutcome
import es.ishigooka.iforgor.backup.BackupImporter
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.data.DosePlan
import es.ishigooka.iforgor.data.EnsureDoseRequest
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.RescheduleRequest
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.domain.SnoozeDecision
import es.ishigooka.iforgor.domain.TimeoutDecision
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.domain.UserActionDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** The doses an action actually changed; empty means the runtime rejected it. */
data class SnoozeOutcome(
    val appliedDoseIds: List<Long>,
) {
    val applied: Boolean get() = appliedDoseIds.isNotEmpty()
}

/** Executes [AlarmPolicy] plans against persistence, alarms, notifications and the ring service. */
class AlarmRuntime(
    private val context: Context,
    private val repository: PillsRepository,
    private val settings: SettingsStore,
    private val scheduler: AlarmScheduler,
    private val notifications: NotificationCenter,
    private val ringSession: RingSession,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) : ScheduleReconciler,
    SettingsUpdater,
    BackupImporter,
    DoseActionRuntime {
    private val entryMutex = Mutex()

    /**
     * Reconciles alarms after a schedule write (R8). The editor is foreground
     * UI, so a due ring may start a service; this never runs the boot
     * materialization loop.
     */
    override suspend fun onScheduleChanged() =
        entryMutex.withLock {
            repository.refresh()
            evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
        }

    /**
     * Persists global settings and re-arms under the same entry mutex as every
     * other runtime pass (settings are read live inside the policy).
     *
     * The preferences are written first; if the reconcile then fails the caller
     * gets [SettingsOutcome.SavedNotArmed] and may retry safely.
     */
    override suspend fun updateSettings(settings: AlarmSettings): SettingsOutcome =
        entryMutex.withLock {
            try {
                this.settings.update(settings)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                return@withLock SettingsOutcome.Failed(error)
            }
            try {
                repository.refresh()
                evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
                SettingsOutcome.Saved
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                SettingsOutcome.SavedNotArmed(error)
            }
        }

    /**
     * Replaces the database and settings with a confirmed backup and reconciles
     * alarms under the same entry mutex as every other runtime pass.
     *
     * The settings update happens first so a failed database replacement never
     * leaves only a partial import; the previous settings are restored when the
     * transaction fails. After the replacement, alarms and notifications that
     * belong to the old data are torn down before the normal policy pass re-arms
     * the imported schedule.
     */
    override suspend fun importBackup(backup: BackupData): BackupImportOutcome =
        entryMutex.withLock {
            repository.refresh()
            val previous = repository.current()
            val previousSettings = settings.settings.value
            try {
                settings.update(backup.settings)
                repository.replaceBackup(backup.database)
            } catch (cancellation: CancellationException) {
                restoreSettings(previousSettings)
                throw cancellation
            } catch (error: Throwable) {
                restoreSettings(previousSettings)
                return@withLock BackupImportOutcome.Failed(error)
            }
            try {
                clearPreviousRuntime(previous)
                evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
                BackupImportOutcome.Imported
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                BackupImportOutcome.ImportedNotArmed(error)
            }
        }

    /** Best-effort rollback; the original import error is the useful one. */
    private fun restoreSettings(value: AlarmSettings) {
        try {
            settings.update(value)
        } catch (_: Throwable) {
            // The database was not changed; keep the original failure outcome.
        }
    }

    /** Removes alarms, notifications and a live ring that belong to replaced rows. */
    private fun clearPreviousRuntime(previous: Snapshot) {
        previous.rules.forEach { scheduler.cancel(it.id) }
        previous.doses.forEach { scheduler.cancelSnooze(it.id) }
        ringSession.end()?.let { ring ->
            scheduler.cancelRingTimeout(ring.doseIds.toLongArray())
        }
        // Also covers a fallback ring or an in-flight service start that is not
        // represented by the ring session. stopService is a no-op when idle.
        RingService.stop(context)
        notifications.cancelAll()
    }

    suspend fun onBoot(allowService: Boolean = true) =
        entryMutex.withLock {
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
        entryMutex.withLock {
            val now = Instant.now(clock)
            val zone = zoneProvider()
            repository.refresh()
            val snapshot = repository.current()
            val rule = snapshot.rules.firstOrNull { it.id == ruleId }
            if (rule == null || snapshot.pills.firstOrNull { it.id == rule.pillId }?.active != true) {
                scheduler.cancel(ruleId)
                evaluateAndApply(now, allowService = true, zone = zone)
                return@withLock
            }
            val expected = Schedule.occurrenceOn(rule, scheduledAt.atZone(zone).toLocalDate(), zone)
            if (expected != scheduledAt) {
                // A stale alarm from an edited rule or an old timezone must not
                // recreate the dose it was supposed to cancel.
                scheduler.scheduleAll(repository.current().rules)
                return@withLock
            }
            repository.ensureDose(rule, scheduledAt, zone)
            evaluateAndApply(now, allowService = true, zone = zone)
        }
    }

    suspend fun onSnoozeAlarm() =
        entryMutex.withLock {
            repository.refresh()
            evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
        }

    /** Applies a user action and returns how many doses it actually changed. */
    override suspend fun onAction(
        action: UserAction,
        doseIds: LongArray,
    ): Int =
        entryMutex.withLock {
            repository.refresh()
            val now = Instant.now(clock)
            val doses = repository.current().doses.associateBy { it.id }
            val applied = mutableListOf<Long>()
            when (action) {
                UserAction.TAKEN ->
                    doseIds.forEach { id ->
                        // Aged-out MISSED rows are outside the snapshot window;
                        // resolve them at the mutation seam so late actions still work (P13, R6).
                        val dose = doses[id] ?: repository.dose(id) ?: return@forEach
                        if (AlarmPolicy.onUserAction(dose, action) == UserActionDecision.Apply &&
                            repository.markTaken(id, now)
                        ) {
                            applied += id
                        }
                    }

                UserAction.SKIPPED ->
                    doseIds.forEach { id ->
                        val dose = doses[id] ?: repository.dose(id) ?: return@forEach
                        if (AlarmPolicy.onUserAction(dose, action) == UserActionDecision.Apply &&
                            repository.markSkipped(id, now)
                        ) {
                            applied += id
                        }
                    }

                UserAction.DISMISS -> {
                    // Dismissing a missed notification is a no-op that must still
                    // clear its notification.
                    finishInteraction(doseIds)
                    return@withLock 0
                }
            }
            if (applied.isNotEmpty()) finishInteraction(applied.toLongArray())
            applied.size
        }

    override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome =
        entryMutex.withLock {
            val now = Instant.now(clock)
            val until = now.plusSeconds(settings.settings.value.defaultSnoozeMinutes * 60L)
            snoozeUntilLocked(doseIds, until, now)
        }

    /**
     * Snoozes until an explicit target (R4, B2).
     *
     * [AlarmPolicy.onManualSnooze] ignores a target that is not after [now] or a
     * dose that is not due yet (B3), so a bad target leaves the ring untouched
     * instead of silently moving it.
     */
    suspend fun onSnoozeUntil(
        doseIds: LongArray,
        until: Instant,
    ): SnoozeOutcome =
        entryMutex.withLock {
            snoozeUntilLocked(doseIds, until, Instant.now(clock))
        }

    private suspend fun snoozeUntilLocked(
        doseIds: LongArray,
        until: Instant,
        now: Instant,
    ): SnoozeOutcome {
        repository.refresh()
        val doses = repository.current().doses.associateBy { it.id }
        val applied = mutableListOf<Long>()
        doseIds.forEach { id ->
            val dose = doses[id] ?: return@forEach
            if (AlarmPolicy.onManualSnooze(dose, until, now) is SnoozeDecision.Accepted &&
                repository.snooze(id, until, auto = false, now = now)
            ) {
                applied += id
            }
        }
        // A rejected target must leave the live ring untouched; only a committed
        // snooze cancels the timeout, the notification and the service.
        if (applied.isNotEmpty()) finishInteraction(applied.toLongArray())
        return SnoozeOutcome(applied)
    }

    suspend fun onRingTimeout(doseIds: List<Long>) =
        entryMutex.withLock {
            val now = Instant.now(clock)
            repository.refresh()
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
                        if (repository.markMissed(id, now)) newlyMissed += dose

                    TimeoutDecision.Ignored -> Unit
                }
            }
            doseIds.forEach { scheduler.cancelSnooze(it) }
            scheduler.cancelRingTimeout(doseIds.toLongArray())
            repository.refresh()
            if (newlyMissed.isNotEmpty()) {
                val pills = snapshot.pills.associateBy { it.id }
                newlyMissed.forEach { notifications.showMissed(it, pills[it.pillId]) }
            }
            notifications.cancelRing()
            RingService.stop(context)
            evaluateAndApply(now, allowService = true, zone = zoneProvider())
        }

    /**
     * Notification fallback when [RingService] could not become a foreground
     * service (Android 15 boot, background-start or type rejection). This is
     * the H6 path: one notification with actions and an AlarmManager timeout.
     */
    suspend fun onRingServiceUnavailable(doseIds: List<Long>) =
        entryMutex.withLock {
            repository.refresh()
            val snapshot = repository.current()
            val doses = snapshot.doses.filter { it.id in doseIds && it.status == DoseStatus.PENDING }
            if (doses.isNotEmpty()) showFallback(doses, snapshot, Instant.now(clock))
        }

    /**
     * Finishes the interaction for the doses an action actually changed.
     *
     * Whether the ring stops is an invariant of the runtime, not of the caller:
     * the live ring is torn down only when one of its doses was acted on, and a
     * missed notification is cleared for every applied dose.
     */
    private suspend fun finishInteraction(doseIds: LongArray) {
        doseIds.forEach { scheduler.cancelSnooze(it) }
        scheduler.cancelRingTimeout(doseIds)
        val ring = ringSession.active()
        if (ring != null && doseIds.any { it in ring.doseIds }) {
            notifications.cancelRing()
            RingService.stop(context)
        }
        repository.refresh()
        notifications.cancelMissed(doseIds)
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
                rules = activeRules(snapshot),
                doses = snapshot.doses,
            )

        // Pause stale cleanup only for rules implicated by a corrupt row. A
        // missing rule may be a corrupt rule, so deleting its pending dose
        // could destroy the only evidence. If the corrupt row cannot be
        // attributed, suspectRuleIds() is null and we skip all cleanup.
        val suspectRuleIds = snapshot.suspectRuleIds()
        val staleDoseIds =
            if (suspectRuleIds == null) {
                emptyList()
            } else {
                plan.stale
                    .filter { it.ruleId !in suspectRuleIds }
                    .map { it.id }
            }
        val outcome =
            repository.applyDosePlan(
                DosePlan(
                    staleDoseIds = staleDoseIds,
                    rescheduled = plan.rescheduled.map { RescheduleRequest(it.dose.id, it.scheduledAt) },
                    missedDoseIds = plan.missed.map { it.id },
                    missedAt = now,
                ),
            )
        // One transaction published one snapshot: cancel snoozes and post
        // missed notifications only for the rows the conditional guards
        // actually changed.
        (outcome.deletedDoseIds + outcome.missedDoseIds).forEach { scheduler.cancelSnooze(it) }
        val afterPlan = repository.current()
        val missed = plan.missed.filter { it.id in outcome.missedDoseIds }
        if (missed.isNotEmpty()) {
            val pills = afterPlan.pills.associateBy { it.id }
            missed.forEach { notifications.showMissed(it, pills[it.pillId]) }
        }

        val ringActive = ringSession.active()
        // The ring service owns notification 42 while its audio plays. A
        // time/zone pass can compute no ring for a ringing dose; cancelling the
        // notification here would hide a still-running alarm. Only the ring
        // owner cancels on end/timeout/action.
        if (plan.ring == null && ringActive == null) notifications.cancelRing()
        plan.ring?.let { group ->
            if (allowService || ringActive != null) {
                // A background FGS start can be rejected on newer Android; the
                // notification fallback is used instead of crashing. A ring
                // that is already foreground may always be merged.
                val ids = group.doses.map { it.id }.toLongArray()
                val started = runCatching { RingService.start(context, ids) }.isSuccess
                if (started) {
                    scheduler.cancelRingTimeout(ids)
                } else {
                    showFallback(group.doses, afterPlan, now)
                }
            } else {
                showFallback(group.doses, afterPlan, now)
            }
        }

        val current = repository.current()
        val nextRuleIds =
            plan.rearm.next
                .map { it.rule.id }
                .toSet()
        current.rules.forEach { if (it.id !in nextRuleIds) scheduler.cancel(it.id) }
        plan.rearm.next.forEach { scheduler.schedule(it) }
        plan.rearm.snoozes.forEach { scheduler.scheduleSnooze(it) }
    }

    private fun activeRules(snapshot: es.ishigooka.iforgor.data.Snapshot): List<AlarmRule> {
        val activePills = snapshot.pills.filter { it.active }.mapTo(mutableSetOf()) { it.id }
        return snapshot.rules.filter { it.pillId in activePills }
    }

    private fun showFallback(
        doses: List<Dose>,
        snapshot: es.ishigooka.iforgor.data.Snapshot,
        now: Instant,
    ) {
        notifications.showRingFallback(
            doses = doses,
            pills = snapshot.pills.associateBy { it.id },
            snoozeMinutes = settings.settings.value.defaultSnoozeMinutes,
        )
        scheduler.scheduleRingTimeout(
            doses.map { it.id }.toLongArray(),
            now.plusSeconds(
                settings.settings.value.ringTimeoutSeconds
                    .toLong(),
            ),
        )
    }
}
