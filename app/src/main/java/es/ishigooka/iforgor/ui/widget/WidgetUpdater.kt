package es.ishigooka.iforgor.ui.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.timeFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * The single serialized render path from the snapshot source to the widget.
 *
 * Updates happen on snapshot emissions (schedule writes, actions, policy
 * passes) and when the provider [refresh]es; there is no polling and the
 * widget never owns an alarm. "Not loaded yet" is [WidgetDisplay.Loading], not
 * an empty dose list; a failed refresh is [WidgetDisplay.Failed]. Renders are
 * mutex-serialized and always read the source's current state, so an older
 * snapshot cannot overwrite a newer one.
 */
class WidgetUpdater(
    context: Context,
    private val source: SnapshotSource,
    private val scope: CoroutineScope,
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val timeFormatProvider: () -> TimeFormat = { timeFormat(context) },
) {
    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    private var loadFailed = false
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            // Wait for a successful read, then follow the published snapshot.
            // Before that the widget keeps the initial "Loading" layout rather
            // than painting the placeholder snapshot as an empty schedule.
            source.loaded.first { it }
            source.snapshot.collect { render(clearError = true) }
        }
    }

    /** Reloads the source and redraws every widget instance for this provider. */
    suspend fun refresh() {
        val failed =
            try {
                source.refresh()
                false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Log.w(TAG, "widget snapshot refresh failed", error)
                true
            }
        renderMutex.withLock {
            loadFailed = failed
            renderLocked()
        }
    }

    private suspend fun render(clearError: Boolean) {
        renderMutex.withLock {
            if (clearError) loadFailed = false
            renderLocked()
        }
    }

    private fun renderLocked() {
        val display =
            when {
                loadFailed -> WidgetDisplay.Failed
                source.loaded.value -> WidgetDisplay.Loaded(widgetState(source.current()))
                else -> WidgetDisplay.Loading
            }
        val manager = AppWidgetManager.getInstance(appContext)
        val ids =
            manager.getAppWidgetIds(
                ComponentName(appContext, PillsWidgetProvider::class.java),
            )
        if (ids.isEmpty()) return
        val views =
            PillsWidgetRemoteViews.build(
                appContext,
                display,
                timeFormatProvider(),
                zoneProvider(),
            )
        ids.forEach { id -> manager.updateAppWidget(id, views) }
    }

    private companion object {
        const val TAG = "WidgetUpdater"
    }
}
