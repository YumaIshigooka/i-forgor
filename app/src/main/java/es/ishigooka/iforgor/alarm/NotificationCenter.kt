package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill

/** Channels and notification builders for ring, missed and foreground states. */
@SuppressLint("MissingPermission")
class NotificationCenter(
    private val context: Context,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val compat = NotificationManagerCompat.from(context)

    fun createChannels() {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RING,
                context.getString(R.string.notification_channel_ring),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RING_FALLBACK,
                context.getString(R.string.notification_channel_ring_fallback),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                setShowBadge(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MISSED,
                context.getString(R.string.notification_channel_missed),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    fun foregroundNotification(): Notification =
        NotificationCompat
            .Builder(context, CHANNEL_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.notification_foreground_title))
            .setContentText(context.getString(R.string.notification_foreground_text))
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(DoseActionIntents.openApp(context))
            .build()

    fun ringNotification(
        doses: List<Dose>,
        pills: Map<Long, Pill>,
        fullScreen: Boolean,
        snoozeMinutes: Int,
        useSystemSound: Boolean,
        ongoing: Boolean = true,
    ): Notification {
        val ids = doses.map { it.id }.toLongArray()
        val names =
            doses
                .mapNotNull { pills[it.pillId]?.name }
                .joinToString(", ")
                .ifBlank { context.getString(R.string.notification_ring_title) }
        val channel = if (useSystemSound) CHANNEL_RING_FALLBACK else CHANNEL_RING
        val builder =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(context.getString(R.string.notification_ring_title))
                .setContentText(names)
                .setStyle(NotificationCompat.BigTextStyle().bigText(names))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                // The silent ring channel already prevents a second sound or
                // vibration while the service plays the chosen alarm. Marking
                // the notification itself silent makes the system suppress its
                // full-screen and heads-up alert behavior.
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(ids, snoozeMinutes))
                .setContentIntent(DoseActionIntents.ringActivity(context, ids))
                .setDeleteIntent(DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_RING_DISMISSED, ids))
                .addAction(
                    0,
                    context.getString(R.string.notification_taken),
                    DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_TAKEN, ids),
                ).addAction(
                    0,
                    context.getString(R.string.notification_snooze, snoozeMinutes),
                    DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_SNOOZE, ids),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_SKIP, ids),
                )
        if (fullScreen && canUseFullScreenIntent()) {
            builder.setFullScreenIntent(DoseActionIntents.ringActivity(context, ids), true)
        }
        return builder.build()
    }

    fun showRing(notification: Notification) {
        compat.notify(RING_NOTIFICATION_ID, notification)
    }

    fun showRingFallback(
        doses: List<Dose>,
        pills: Map<Long, Pill>,
        snoozeMinutes: Int,
    ) {
        if (doses.isEmpty()) return
        compat.notify(
            RING_NOTIFICATION_ID,
            ringNotification(
                doses = doses,
                pills = pills,
                fullScreen = false,
                snoozeMinutes = snoozeMinutes,
                useSystemSound = true,
                ongoing = false,
            ),
        )
    }

    fun showMissed(
        dose: Dose,
        pill: Pill?,
    ) {
        val name = pill?.name ?: context.getString(R.string.notification_missed_title)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_MISSED)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(context.getString(R.string.notification_missed_title))
                .setContentText(context.getString(R.string.notification_missed_text, name))
                .setStyle(NotificationCompat.BigTextStyle().bigText(name))
                .addExtras(Bundle().apply { putLong(EXTRA_DOSE_ID, dose.id) })
                .setAutoCancel(true)
                .setGroup(GROUP_MISSED)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(DoseActionIntents.openApp(context))
                .setDeleteIntent(DoseActionIntents.missedDismissed(context, dose.id))
                .addAction(
                    0,
                    context.getString(R.string.notification_taken_late),
                    DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_TAKEN, dose.id, 0),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_SKIP, dose.id, 1),
                ).build()
        compat.notify(missedId(dose.id), notification)
        compat.notify(MISSED_GROUP_ID, missedGroupSummary())
    }

    fun cancelMissed(ids: LongArray) {
        ids.forEach { compat.cancel(missedId(it)) }
        pruneMissedGroup()
    }

    /**
     * Dose ids of the missed notifications currently in the tray.
     *
     * New notifications carry the id in their extras. Older notifications from
     * before the extra existed fall back to the invertible per-dose id.
     */
    fun activeMissedDoseIds(): Set<Long> =
        manager.activeNotifications
            .asSequence()
            .filter { it.notification.group == GROUP_MISSED && it.id != MISSED_GROUP_ID }
            .mapNotNull { missedDoseId(it.id, it.notification) }
            .toSet()

    /** Removes the group summary once the user has dismissed every missed-dose child. */
    fun pruneMissedGroup() {
        val hasMissedChildren =
            manager.activeNotifications.any {
                it.notification.group == GROUP_MISSED && it.id != MISSED_GROUP_ID
            }
        if (!hasMissedChildren) compat.cancel(MISSED_GROUP_ID)
    }

    private fun missedGroupSummary(): Notification =
        NotificationCompat
            .Builder(context, CHANNEL_MISSED)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.notification_missed_group))
            .setGroup(GROUP_MISSED)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(DoseActionIntents.openApp(context))
            .build()

    fun cancelRing() {
        compat.cancel(RING_NOTIFICATION_ID)
    }

    /** Clears every notification this app posted, including stale missed doses. */
    fun cancelAll() {
        compat.cancelAll()
    }

    private fun publicVersion(
        ids: LongArray,
        snoozeMinutes: Int,
    ): Notification =
        NotificationCompat
            .Builder(context, CHANNEL_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notification_ring_title))
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(DoseActionIntents.openApp(context))
            .addAction(
                0,
                context.getString(R.string.notification_taken),
                DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_TAKEN, ids),
            ).addAction(
                0,
                context.getString(R.string.notification_snooze, snoozeMinutes),
                DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_SNOOZE, ids),
            ).addAction(
                0,
                context.getString(R.string.notification_skip),
                DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_SKIP, ids),
            ).build()

    private fun canUseFullScreenIntent(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            manager.canUseFullScreenIntent()

    private fun missedId(doseId: Long): Int = MISSED_BASE + (doseId xor (doseId ushr 32)).toInt()

    private fun missedDoseId(
        notificationId: Int,
        notification: Notification,
    ): Long? {
        val stored = notification.extras?.getLong(EXTRA_DOSE_ID, Long.MIN_VALUE) ?: Long.MIN_VALUE
        if (stored != Long.MIN_VALUE) return stored
        val offset = notificationId - MISSED_BASE
        return if (offset >= 0) offset.toLong() else null
    }

    private companion object {
        const val CHANNEL_RING = "ring"
        const val CHANNEL_RING_FALLBACK = "ring_fallback"
        const val CHANNEL_MISSED = "missed"
        val RING_NOTIFICATION_ID = RingService.NOTIFICATION_ID
        const val GROUP_MISSED = "missed"
        const val MISSED_BASE = 2000
        const val MISSED_GROUP_ID = MISSED_BASE - 1
        const val EXTRA_DOSE_ID = "es.ishigooka.iforgor.extra.DOSE_ID"
    }
}
