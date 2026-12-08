package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import es.ishigooka.iforgor.MainActivity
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
            .setContentIntent(contentIntent())
            .build()

    fun ringNotification(
        doses: List<Dose>,
        pills: Map<Long, Pill>,
        fullScreen: Boolean,
        snoozeMinutes: Int,
    ): Notification {
        val ids = doses.map { it.id }.toLongArray()
        val names =
            doses
                .mapNotNull { pills[it.pillId]?.name }
                .joinToString(", ")
                .ifBlank { context.getString(R.string.notification_ring_title) }
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_RING)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(context.getString(R.string.notification_ring_title))
                .setContentText(names)
                .setStyle(NotificationCompat.BigTextStyle().bigText(names))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setOngoing(true)
                .setAutoCancel(false)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentIntent())
                .addAction(
                    0,
                    context.getString(R.string.notification_taken),
                    action(AlarmActionReceiver.ACTION_TAKEN, ids, 1),
                ).addAction(
                    0,
                    context.getString(R.string.notification_snooze, snoozeMinutes),
                    action(AlarmActionReceiver.ACTION_SNOOZE, ids, 2),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    action(AlarmActionReceiver.ACTION_SKIP, ids, 3),
                )
        if (fullScreen) builder.setFullScreenIntent(contentIntent(), true)
        return builder.build()
    }

    fun showRing(notification: Notification) {
        compat.notify(RING_NOTIFICATION_ID, notification)
    }

    fun showMissedSummary(
        doses: List<Dose>,
        pills: Map<Long, Pill>,
    ) {
        if (doses.isEmpty()) return
        val ids = doses.map { it.id }.toLongArray()
        val names =
            doses
                .mapNotNull { pills[it.pillId]?.name }
                .joinToString(", ")
                .ifBlank { context.getString(R.string.notification_missed_title) }
        val text =
            if (doses.size == 1) {
                context.getString(R.string.notification_missed_text, names)
            } else {
                context.resources.getQuantityString(R.plurals.notification_missed_many, doses.size, doses.size)
            }
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_MISSED)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(context.getString(R.string.notification_missed_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(names))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(contentIntent())
                .addAction(
                    0,
                    context.getString(R.string.notification_taken),
                    action(AlarmActionReceiver.ACTION_TAKEN, ids, 4),
                ).addAction(
                    0,
                    context.getString(R.string.notification_skip),
                    action(AlarmActionReceiver.ACTION_SKIP, ids, 5),
                ).build()
        compat.notify(MISSED_SUMMARY_ID, notification)
    }

    fun cancelRing() {
        compat.cancel(RING_NOTIFICATION_ID)
    }

    fun cancelMissed() {
        compat.cancel(MISSED_SUMMARY_ID)
    }

    private fun action(
        action: String,
        ids: LongArray,
        request: Int,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, AlarmActionReceiver::class.java)
                .setAction(action)
                .putExtra(AlarmActionReceiver.EXTRA_DOSE_IDS, ids),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun contentIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val CHANNEL_RING = "ring"
        const val CHANNEL_MISSED = "missed"
        const val RING_NOTIFICATION_ID = 42
        const val MISSED_SUMMARY_ID = 2000
    }
}
