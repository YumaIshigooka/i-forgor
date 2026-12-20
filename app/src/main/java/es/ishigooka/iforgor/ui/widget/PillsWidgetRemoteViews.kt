package es.ishigooka.iforgor.ui.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionIntents
import es.ishigooka.iforgor.ui.common.TimeFormat
import java.time.ZoneId

/**
 * Renders the widget with RemoteViews (O8: no Glance dependency, no Compose
 * runtime in the launcher). Taken uses [DoseActionIntents] for both a real
 * dose and a projected occurrence, so the runtime owns policy, teardown and
 * the next snapshot.
 *
 * Rows are added from one row template; the only row cap is the state list
 * produced by [widgetState].
 */
object PillsWidgetRemoteViews {
    fun build(
        context: Context,
        display: WidgetDisplay,
        timeFormat: TimeFormat,
        zone: ZoneId,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_pills)
        views.setOnClickPendingIntent(R.id.widget_root, DoseActionIntents.openApp(context))
        views.removeAllViews(R.id.widget_rows)
        when (display) {
            WidgetDisplay.Loading -> showMessage(views, context.getString(R.string.widget_loading))
            WidgetDisplay.Failed -> showMessage(views, context.getString(R.string.widget_load_failed))
            is WidgetDisplay.Loaded -> {
                val doses = display.state.doses
                if (doses.isEmpty()) {
                    showMessage(views, context.getString(R.string.widget_empty))
                } else {
                    views.setViewVisibility(R.id.widget_message, View.GONE)
                    doses.forEach { dose ->
                        views.addView(R.id.widget_rows, row(context, dose, timeFormat, zone))
                    }
                }
            }
        }
        return views
    }

    private fun showMessage(
        views: RemoteViews,
        text: String,
    ) {
        views.setViewVisibility(R.id.widget_message, View.VISIBLE)
        views.setTextViewText(R.id.widget_message, text)
    }

    private fun row(
        context: Context,
        dose: WidgetDose,
        timeFormat: TimeFormat,
        zone: ZoneId,
    ): RemoteViews {
        val row = RemoteViews(context.packageName, R.layout.widget_row)
        val pill = dose.pillName ?: context.getString(R.string.widget_unknown_pill)
        val time = widgetTimeLabel(dose.dueAt, timeFormat, zone)
        row.setTextViewText(R.id.widget_pill, pill)
        row.setTextViewText(R.id.widget_time, time)
        row.setTextViewText(
            R.id.widget_take,
            context.getString(
                when {
                    dose.late -> R.string.notification_taken_late
                    dose.takeEarly -> R.string.widget_take_early
                    else -> R.string.notification_taken
                },
            ),
        )
        val action =
            dose.doseId?.let { DoseActionIntents.widgetTaken(context, it) }
                ?: DoseActionIntents.scheduledTaken(context, dose.ruleId, dose.scheduledAt)
        row.setOnClickPendingIntent(R.id.widget_take, action)
        row.setContentDescription(
            R.id.widget_take,
            context.getString(R.string.widget_take_description, pill, time),
        )
        return row
    }
}
