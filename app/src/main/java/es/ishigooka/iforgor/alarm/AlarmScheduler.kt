package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Occurrence
import es.ishigooka.iforgor.domain.Schedule
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * One alarm per rule and one per pending snooze. Exact when the user grants
 * exact-alarm access; otherwise it falls back to an inexact idle alarm.
 */
class AlarmScheduler(
    private val context: Context,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun scheduleAll(rules: List<AlarmRule>) {
        rules.forEach(::schedule)
    }

    fun schedule(rule: AlarmRule) {
        cancel(rule.id)
        val at = Schedule.nextOccurrence(rule, Instant.now(clock), zoneProvider()) ?: return
        arm(at, alarmIntent(rule.id, at))
    }

    fun schedule(occurrence: Occurrence) {
        cancel(occurrence.rule.id)
        arm(occurrence.scheduledAt, alarmIntent(occurrence.rule.id, occurrence.scheduledAt))
    }

    fun cancel(ruleId: Long) {
        alarmManager.cancel(alarmIntent(ruleId, null))
    }

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    fun scheduleRingTimeout(
        ids: LongArray,
        at: Instant,
    ) {
        cancelRingTimeout(ids)
        arm(at, ringTimeoutIntent(ids))
    }

    fun cancelRingTimeout(ids: LongArray) {
        alarmManager.cancel(ringTimeoutIntent(ids))
    }

    fun scheduleSnooze(dose: Dose) {
        val until = dose.snoozedUntil ?: return
        if (!until.isAfter(Instant.now(clock))) return
        cancelSnooze(dose.id)
        arm(until, snoozeIntent(dose.id))
    }

    fun cancelSnooze(doseId: Long) {
        alarmManager.cancel(snoozeIntent(doseId))
    }

    @SuppressLint("ScheduleExactAlarm")
    private fun arm(
        at: Instant,
        intent: PendingIntent,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            // The user has not granted exact alarms; still deliver, just inexactly.
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), intent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), intent)
        }
    }

    private fun alarmIntent(
        ruleId: Long,
        at: Instant?,
    ): PendingIntent {
        val intent =
            Intent(context, AlarmReceiver::class.java)
                .setAction(AlarmReceiver.ACTION_ALARM)
                .putExtra(AlarmReceiver.EXTRA_RULE_ID, ruleId)
        if (at != null) intent.putExtra(AlarmReceiver.EXTRA_SCHEDULED_AT, at.toEpochMilli())
        return PendingIntent.getBroadcast(context, requestCode(ruleId), intent, FLAGS)
    }

    private fun ringTimeoutIntent(ids: LongArray): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            RING_TIMEOUT_REQUEST_BASE + ids.contentHashCode(),
            Intent(context, AlarmReceiver::class.java)
                .setAction(AlarmReceiver.ACTION_RING_TIMEOUT)
                .putExtra(AlarmReceiver.EXTRA_DOSE_IDS, ids),
            FLAGS,
        )

    private fun snoozeIntent(doseId: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            SNOOZE_REQUEST_BASE + requestCode(doseId),
            Intent(context, AlarmReceiver::class.java)
                .setAction(AlarmReceiver.ACTION_SNOOZE_ALARM),
            FLAGS,
        )

    private fun requestCode(id: Long): Int = (id xor (id ushr 32)).toInt()

    private companion object {
        const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        const val SNOOZE_REQUEST_BASE = 100_000
        const val RING_TIMEOUT_REQUEST_BASE = 200_000
    }
}
