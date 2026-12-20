package es.ishigooka.iforgor.ui.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import es.ishigooka.iforgor.IForgorApp
import kotlinx.coroutines.launch

/**
 * Widget entry point. A launcher update, boot, a date/time/timezone change or
 * the widget's once-daily refresh redraws from the source. The app-scoped
 * snapshot observer handles in-process writes. All rendering goes through
 * [WidgetUpdater].
 */
class PillsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        refreshAndUpdate(context)
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_DAY_REFRESH,
            -> refreshAndUpdate(context)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        (context.applicationContext as? IForgorApp)?.container?.widgets?.cancelDailyRefresh()
    }

    private fun refreshAndUpdate(context: Context) {
        val app = context.applicationContext as? IForgorApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                app.container.widgets.refresh()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_DAY_REFRESH = "es.ishigooka.iforgor.action.WIDGET_DAY_REFRESH"
    }
}
