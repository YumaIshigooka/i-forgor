package es.ishigooka.iforgor.alarm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import es.ishigooka.iforgor.MainActivity
import es.ishigooka.iforgor.ui.ring.RingActivity
import java.time.Instant

/**
 * The single owner of dose-action PendingIntent identity.
 *
 * PendingIntent identity is request code plus the Intent's filterEquals fields
 * (action, data, type, package, component, categories); extras are ignored.
 * Ring, missed and widget actions share the receiver and often the action, so
 * they are separated by kind-specific data URIs instead of hash-based request
 * codes. Extras can therefore change without changing the identity, and a
 * widget row can never overwrite a ring group's action.
 */
object DoseActionIntents {
    fun ring(
        context: Context,
        action: String,
        ids: LongArray,
    ): PendingIntent =
        broadcast(
            context = context,
            action = action,
            ids = ids,
            request = ringRequest(action),
            data = "iforgor://dose-action/ring".toUri(),
        )

    fun missed(
        context: Context,
        action: String,
        doseId: Long,
        actionIndex: Int,
    ): PendingIntent =
        broadcast(
            context = context,
            action = action,
            ids = longArrayOf(doseId),
            request = 0,
            data = "iforgor://dose-action/missed/$actionIndex/$doseId".toUri(),
        )

    /** Runs only to refresh the missed-group summary after the user dismisses a child. */
    fun missedDismissed(
        context: Context,
        doseId: Long,
    ): PendingIntent =
        broadcast(
            context = context,
            action = AlarmActionReceiver.ACTION_MISSED_DISMISSED,
            ids = longArrayOf(doseId),
            request = 0,
            data = "iforgor://dose-action/missed-dismissed/$doseId".toUri(),
        )

    fun widgetTaken(
        context: Context,
        doseId: Long,
    ): PendingIntent =
        broadcast(
            context = context,
            action = AlarmActionReceiver.ACTION_TAKEN,
            ids = longArrayOf(doseId),
            request = 0,
            data = "iforgor://dose-action/widget/$doseId".toUri(),
        )

    /**
     * Takes an occurrence projected from the schedule rather than a dose row.
     * The data URI covers the rule and instant, so two projected occurrences
     * cannot replace each other's PendingIntent.
     */
    fun scheduledTaken(
        context: Context,
        ruleId: Long,
        scheduledAt: Instant,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AlarmActionReceiver::class.java)
                .setAction(AlarmActionReceiver.ACTION_SCHEDULED_TAKEN)
                .setData("iforgor://dose-action/scheduled/$ruleId/${scheduledAt.toEpochMilli()}".toUri())
                .putExtra(AlarmActionReceiver.EXTRA_RULE_ID, ruleId)
                .putExtra(AlarmActionReceiver.EXTRA_SCHEDULED_AT, scheduledAt.toEpochMilli()),
            FLAGS,
        )

    fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            FLAGS,
        )

    fun ringActivity(
        context: Context,
        ids: LongArray,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            7,
            Intent(context, RingActivity::class.java)
                .putExtra(RingActivity.EXTRA_DOSE_IDS, ids)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            FLAGS,
        )

    private fun broadcast(
        context: Context,
        action: String,
        ids: LongArray,
        request: Int,
        data: Uri,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, AlarmActionReceiver::class.java)
                .setAction(action)
                .setData(data)
                .putExtra(AlarmActionReceiver.EXTRA_DOSE_IDS, ids),
            FLAGS,
        )

    private fun ringRequest(action: String): Int =
        when (action) {
            AlarmActionReceiver.ACTION_TAKEN -> 1
            AlarmActionReceiver.ACTION_SNOOZE -> 2
            AlarmActionReceiver.ACTION_SKIP -> 3
            AlarmActionReceiver.ACTION_RING_DISMISSED -> 6
            else -> error("Unknown ring action: $action")
        }

    private const val FLAGS =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
}
