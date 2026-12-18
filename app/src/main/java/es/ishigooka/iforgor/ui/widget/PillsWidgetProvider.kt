package es.ishigooka.iforgor.ui.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.util.Log
import es.ishigooka.iforgor.IForgorApp
import kotlinx.coroutines.launch

/**
 * Widget entry point. A launcher update, a timezone/time change or a restored
 * widget refreshes the bounded snapshot and redraws; the app-scoped snapshot
 * observer handles in-process writes.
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
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> refreshAndUpdate(context)
        }
    }

    private fun refreshAndUpdate(context: Context) {
        val app = context.applicationContext as? IForgorApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                runCatching { app.container.repository.refresh() }
                    .onFailure { Log.w(TAG, "widget snapshot refresh failed", it) }
                app.container.widgets.updateNow()
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "PillsWidgetProvider"
    }
}
