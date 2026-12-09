package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import es.ishigooka.iforgor.MainActivity
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.ring.RingActivity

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
            .setContentIntent(contentIntent())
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
                .setSilent(!useSystemSound)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(ids, snoozeMinutes))
                .setContentIntent(ringContentIntent(ids))
                .setDeleteIntent(action(AlarmActionReceiver.ACTION_RING_DISMISSED, ids, 6, fromRing = true))
                .addAction(
                    0,
                    context.getString(R.string.notification_taken),
                    action(AlarmActionReceiver.ACTION_TAKEN, ids, 1, fromRing = true),
                ).addAction(
                    0,
                    context.getString(R.string.notification_snooze, snoozeMinutes),
                    action(AlarmActionReceiver.ACTION_SNOOZE, ids, 2, fromRing = true),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    action(AlarmActionReceiver.ACTION_SKIP, ids, 3, fromRing = true),
                )
        if (fullScreen && canUseFullScreenIntent()) {
            builder.setFullScreenIntent(ringContentIntent(ids), true)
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
        val ids = longArrayOf(dose.id)
        val name = pill?.name ?: context.getString(R.string.notification_missed_title)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_MISSED)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(context.getString(R.string.notification_missed_title))
                .setContentText(context.getString(R.string.notification_missed_text, name))
                .setStyle(NotificationCompat.BigTextStyle().bigText(name))
                .setAutoCancel(true)
                .setGroup(GROUP_MISSED)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(contentIntent())
                .addAction(
                    0,
                    context.getString(R.string.notification_taken_late),
                    action(
                        AlarmActionReceiver.ACTION_TAKEN,
                        ids,
                        missedActionRequest(dose.id, 0),
                        fromRing = false,
                    ),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    action(
                        AlarmActionReceiver.ACTION_SKIP,
                        ids,
                        missedActionRequest(dose.id, 1),
                        fromRing = false,
                    ),
                ).build()
        compat.notify(missedId(dose.id), notification)
    }

    fun cancelMissed(ids: LongArray) {
        ids.forEach { compat.cancel(missedId(it)) }
    }

    fun cancelRing() {
        compat.cancel(RING_NOTIFICATION_ID)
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
            .setContentIntent(contentIntent())
            .addAction(
                0,
                context.getString(R.string.notification_taken),
                action(AlarmActionReceiver.ACTION_TAKEN, ids, 1, fromRing = true),
            ).addAction(
                0,
                context.getString(R.string.notification_snooze, snoozeMinutes),
                action(AlarmActionReceiver.ACTION_SNOOZE, ids, 2, fromRing = true),
            ).addAction(
                0,
                context.getString(R.string.notification_skip),
                action(AlarmActionReceiver.ACTION_SKIP, ids, 3, fromRing = true),
            ).build()

    private fun action(
        action: String,
        ids: LongArray,
        request: Int,
        fromRing: Boolean,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, AlarmActionReceiver::class.java)
                .setAction(action)
                .putExtra(AlarmActionReceiver.EXTRA_DOSE_IDS, ids)
                .putExtra(AlarmActionReceiver.EXTRA_FROM_RING, fromRing),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun canUseFullScreenIntent(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            manager.canUseFullScreenIntent()

    private fun ringContentIntent(ids: LongArray): PendingIntent =
        PendingIntent.getActivity(
            context,
            RING_CONTENT_REQUEST,
            Intent(context, RingActivity::class.java)
                .putExtra(RingActivity.EXTRA_DOSE_IDS, ids)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun missedId(doseId: Long): Int = MISSED_BASE + (doseId xor (doseId ushr 32)).toInt()

    // PendingIntent identity is request code + action/component/data; extras
    // are not part of it. Per-dose request codes are required so two missed
    // notifications cannot share an action target.
    internal fun missedActionRequest(
        doseId: Long,
        action: Int,
    ): Int = MISSED_ACTION_BASE + (doseId xor (doseId ushr 32)).toInt() * 2 + action

    private fun contentIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val CHANNEL_RING = "ring"
        const val CHANNEL_RING_FALLBACK = "ring_fallback"
        const val CHANNEL_MISSED = "missed"
        val RING_NOTIFICATION_ID = RingService.NOTIFICATION_ID
        const val RING_CONTENT_REQUEST = 7
        const val GROUP_MISSED = "missed"
        const val MISSED_BASE = 2000
        const val MISSED_ACTION_BASE = 20_000
    }
}
