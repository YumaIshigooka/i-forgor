package es.ishigooka.iforgor.ui.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Pushes the published snapshot to the home-screen widget.
 *
 * Updates happen on snapshot emissions (schedule writes, actions, policy
 * passes) and when the widget asks for a refresh; there is no polling and the
 * widget never owns an alarm.
 */
class WidgetUpdater(
    context: Context,
    private val repository: PillsRepository,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    fun start() {
        scope.launch {
            repository.snapshot.collect { snapshot ->
                runCatching { render(snapshot) }
                    .onFailure { Log.w(TAG, "widget update failed", it) }
            }
        }
    }

    fun updateNow() {
        runCatching { render(repository.current()) }
            .onFailure { Log.w(TAG, "widget update failed", it) }
    }

    private fun render(snapshot: Snapshot) {
        val manager = AppWidgetManager.getInstance(appContext)
        val ids =
            manager.getAppWidgetIds(
                ComponentName(appContext, PillsWidgetProvider::class.java),
            )
        if (ids.isEmpty()) return
        val views = PillsWidgetRemoteViews.build(appContext, widgetState(snapshot))
        ids.forEach { id -> manager.updateAppWidget(id, views) }
    }

    private companion object {
        const val TAG = "WidgetUpdater"
    }
}
