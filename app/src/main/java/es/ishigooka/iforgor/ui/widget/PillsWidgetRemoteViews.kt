package es.ishigooka.iforgor.ui.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import es.ishigooka.iforgor.MainActivity
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.AlarmActionReceiver
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

private data class WidgetRow(
    val rowId: Int,
    val pillId: Int,
    val timeId: Int,
    val takeId: Int,
)

/**
 * Renders the widget with RemoteViews (O8: no Glance dependency, no Compose
 * runtime in the launcher). Taken reuses the existing notification action
 * broadcast, so the runtime owns policy, teardown and the next snapshot.
 */
object PillsWidgetRemoteViews {
    private val rows =
        listOf(
            WidgetRow(
                rowId = R.id.widget_row_1,
                pillId = R.id.widget_pill_1,
                timeId = R.id.widget_time_1,
                takeId = R.id.widget_take_1,
            ),
            WidgetRow(
                rowId = R.id.widget_row_2,
                pillId = R.id.widget_pill_2,
                timeId = R.id.widget_time_2,
                takeId = R.id.widget_take_2,
            ),
        )

    fun build(
        context: Context,
        state: WidgetState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_pills)
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
        if (state.doses.isEmpty()) {
            views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
            rows.forEach { views.setViewVisibility(it.rowId, View.GONE) }
            return views
        }
        views.setViewVisibility(R.id.widget_empty, View.GONE)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        rows.forEachIndexed { index, row ->
            val dose = state.doses.getOrNull(index)
            if (dose == null) {
                views.setViewVisibility(row.rowId, View.GONE)
            } else {
                views.setViewVisibility(row.rowId, View.VISIBLE)
                val pill = dose.pillName ?: context.getString(R.string.widget_unknown_pill)
                val time = timeLabel(context, dose.dueAt, zone, today)
                views.setTextViewText(row.pillId, pill)
                views.setTextViewText(row.timeId, time)
                views.setTextViewText(row.takeId, context.getString(R.string.notification_taken))
                views.setOnClickPendingIntent(row.takeId, takeIntent(context, dose.doseId))
                views.setContentDescription(
                    row.takeId,
                    context.getString(R.string.widget_take_description, pill, time),
                )
            }
        }
        return views
    }

    private fun timeLabel(
        context: Context,
        dueAt: Instant,
        zone: ZoneId,
        today: LocalDate,
    ): String {
        val date = Date.from(dueAt)
        val time = DateFormat.getTimeFormat(context).format(date)
        return if (dueAt.atZone(zone).toLocalDate() == today) {
            time
        } else {
            "${DateFormat.getMediumDateFormat(context).format(date)} $time"
        }
    }

    private fun takeIntent(
        context: Context,
        doseId: Long,
    ): PendingIntent {
        val intent =
            Intent(context, AlarmActionReceiver::class.java)
                .setAction(AlarmActionReceiver.ACTION_TAKEN)
                .putExtra(AlarmActionReceiver.EXTRA_DOSE_IDS, longArrayOf(doseId))
        return PendingIntent.getBroadcast(
            context,
            (doseId xor (doseId ushr 32)).toInt(),
            intent,
            PENDING_FLAGS,
        )
    }

    private fun openApp(context: Context): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 0, intent, PENDING_FLAGS)
    }

    private const val PENDING_FLAGS =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
}
