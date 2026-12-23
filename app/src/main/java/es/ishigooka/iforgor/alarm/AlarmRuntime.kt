package es.ishigooka.iforgor.alarm

import android.content.Context
import android.util.Log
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
import es.ishigooka.iforgor.domain.OccurrenceResolver
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.domain.SnoozeDecision
import es.ishigooka.iforgor.domain.TimeoutDecision
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.domain.UserActionDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val notificationLifetime = NotificationLifetime(notifications, repository)

    /** The ids of the last runtime-owned fallback ring timeout, for import cleanup. */
    private var fallbackRingIds: LongArray? = null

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
     * A confirmed import is deliberately non-cancellable: once called, it either
     * completes or returns a truthful outcome. This closes the window where a
     * cancellation after the SQLite commit used to restore old settings while
     * leaving the new rows behind. Settings still live in SharedPreferences, so
     * a process death between the settings write and the database commit is not
     * journaled; see O10 in docs/alarm-policy.md.
     */
    override suspend fun importBackup(backup: BackupData): BackupImportOutcome =
        withContext(NonCancellable) {
            entryMutex.withLock { importBackupLocked(backup) }
        }

    private suspend fun importBackupLocked(backup: BackupData): BackupImportOutcome {
        val previous =
            try {
                repository.refresh()
                repository.current()
            } catch (error: Throwable) {
                Log.e("AlarmRuntime", "backup import could not read the snapshot", error)
                return BackupImportOutcome.Failed(settingsRestored = true)
            }
        val previousSettings = settings.settings.value
        try {
            settings.update(backup.settings)
        } catch (error: Throwable) {
            Log.e("AlarmRuntime", "backup import could not write settings", error)
            return BackupImportOutcome.Failed(settingsRestored = restoreSettings(previousSettings))
        }
        try {
            repository.replaceBackup(backup.database)
        } catch (error: Throwable) {
            Log.e("AlarmRuntime", "backup import could not replace the database", error)
            return BackupImportOutcome.Failed(settingsRestored = restoreSettings(previousSettings))
        }
        return try {
            clearPreviousRuntime(previous)
            evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
            BackupImportOutcome.Imported
        } catch (error: Throwable) {
            Log.e("AlarmRuntime", "backup import could not re-arm alarms", error)
            BackupImportOutcome.ImportedNotArmed
        }
    }

    /** Restores previous preferences; false means the caller must not claim they are unchanged. */
    private fun restoreSettings(value: AlarmSettings): Boolean =
        try {
            settings.update(value)
            true
        } catch (error: Throwable) {
            Log.e("AlarmRuntime", "backup import could not restore settings", error)
            false
        }

    /** Removes alarms, notifications and a live ring that belong to replaced rows. */
    private fun clearPreviousRuntime(previous: Snapshot) {
        previous.rules.forEach { scheduler.cancel(it.id) }
        previous.doses.forEach { scheduler.cancelSnooze(it.id) }
        fallbackRingIds?.let { scheduler.cancelRingTimeout(it) }
        fallbackRingIds = null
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
            val occurrences = OccurrenceResolver(snapshot.doses, zone)
            val requests =
                snapshot.rules
                    .filter { it.enabled }
                    .mapNotNull { rule ->
                        val previous = Schedule.previousOccurrence(rule, now, zone) ?: return@mapNotNull null
                        val date = previous.atZone(zone).toLocalDate()
                        // A zone move can change which local date the rule's
                        // latest occurrence maps to. Never backfill a date on
                        // or before a live dose for the rule: the newer row is
                        // the same reminder after the boundary (G3). A future
                        // terminal row belongs to a later slot and does not
                        // hide an earlier missed one.
                        if (occurrences.blocksCatchUp(rule, date, now)) {
                            null
                        } else {
                            EnsureDoseRequest(rule, previous)
                        }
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
            val localDate = scheduledAt.atZone(zone).toLocalDate()
            val expected = Schedule.occurrenceOn(rule, localDate, zone)
            if (expected != scheduledAt) {
                // A stale alarm from an edited rule or an old timezone must not
                // recreate the dose it was supposed to cancel. Reconcile from
                // the policy instead of re-arming a raw next occurrence, which
                // could target an occurrence the user already resolved.
                evaluateAndApply(now, allowService = true, zone = zone)
                return@withLock
            }
            // The same identity guard as boot catch-up: an alarm for an older
            // local date must not recreate a dose behind an existing later row,
            // unless that row is a future terminal occurrence the user resolved.
            val occurrences = OccurrenceResolver(snapshot.doses, zone)
            if (!occurrences.blocksCatchUp(rule, localDate, now)) {
                repository.ensureDose(rule, scheduledAt, zone)
            }
            evaluateAndApply(now, allowService = true, zone = zone)
        }
    }

    suspend fun onSnoozeAlarm() =
        entryMutex.withLock {
            repository.refresh()
            evaluateAndApply(Instant.now(clock), allowService = true, zone = zoneProvider())
        }

    /**
     * Applies Taken or Skipped to an occurrence that only exists as a schedule
     * projection in the widget or Today UI.
     *
     * The occurrence is validated against the current rule and materialized
     * first, then the normal action path runs. A stale projection (the rule was
     * edited or the pill was paused) is a no-op.
     */
    override suspend fun onScheduledAction(
        action: UserAction,
        ruleId: Long,
        scheduledAt: Instant,
    ): Int {
        if (action != UserAction.TAKEN && action != UserAction.SKIPPED) return 0
        val doseId =
            entryMutex.withLock {
                repository.refresh()
                val zone = zoneProvider()
                val snapshot = repository.current()
                val rule = snapshot.rules.firstOrNull { it.id == ruleId } ?: return@withLock null
                if (!rule.enabled || snapshot.pills.firstOrNull { it.id == rule.pillId }?.active != true) {
                    return@withLock null
                }
                val localDate = scheduledAt.atZone(zone).toLocalDate()
                if (Schedule.occurrenceOn(rule, localDate, zone) != scheduledAt) {
                    return@withLock null
                }
                repository.ensureDose(rule, scheduledAt, zone)?.id
            } ?: return 0
        return onAction(action, longArrayOf(doseId))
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
        notificationLifetime.pruneMissed()
        pruneDeadRings()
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

    /**
     * Tears down runtime-owned rings whose dose rows are no longer pending.
     *
     * A live ring must survive a time/zone pass that merely omits it from the
     * plan (R10), so only a missing or terminal row ends it. Snooze and
     * ring-timeout alarms are one-shot and re-evaluate current state when they
     * fire.
     */
    private suspend fun pruneDeadRings() {
        ringSession.active()?.let { ring ->
            if (ring.doseIds.any { repository.dose(it)?.status != DoseStatus.PENDING }) {
                ringSession.end()
                scheduler.cancelRingTimeout(ring.doseIds.toLongArray())
                notifications.cancelRing()
                RingService.stop(context)
            }
        }
    }

    private fun activeRules(snapshot: es.ishigooka.iforgor.data.Snapshot): List<AlarmRule> {
        val activePills = snapshot.pills.filter { it.active }.mapTo(mutableSetOf()) { it.id }
        return snapshot.rules.filter { it.pillId in activePills }
    }

    private fun showFallback(
        doses: List<Dose>,
        snapshot: Snapshot,
        now: Instant,
    ) {
        val ids = doses.map { it.id }.toLongArray()
        fallbackRingIds = ids
        notifications.showRingFallback(
            doses = doses,
            pills = snapshot.pills.associateBy { it.id },
            snoozeMinutes = settings.settings.value.defaultSnoozeMinutes,
        )
        scheduler.scheduleRingTimeout(
            ids,
            now.plusSeconds(
                settings.settings.value.ringTimeoutSeconds
                    .toLong(),
            ),
        )
    }
}
