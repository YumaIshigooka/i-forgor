package es.ishigooka.iforgor.ui.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import es.ishigooka.iforgor.data.SnapshotReadState
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.WIDGET_MISSED_GRACE_HOURS
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.timeFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.temporal.ChronoUnit

/**
 * The single serialized render path from the snapshot source to the widget.
 *
 * Updates happen on snapshot emissions (schedule writes, actions, policy
 * passes), when the provider refreshes, and at the next local day rollover or
 * the widget's missed-grace boundary (03:00 local). There is no polling.
 * "Not loaded yet" is [WidgetDisplay.Loading], not an empty dose list; a failed
 * refresh is [WidgetDisplay.Failed]. Renders are mutex-serialized and always
 * read the source's current state, so an older snapshot cannot overwrite a
 * newer one.
 */
class WidgetUpdater(
    context: Context,
    private val source: SnapshotSource,
    private val scope: CoroutineScope,
    private val settings: StateFlow<AlarmSettings> = MutableStateFlow(AlarmSettings()),
    private val time: AppTime = AppTime.Default,
    private val timeFormatProvider: () -> TimeFormat = { timeFormat(context) },
) {
    private val appContext = context.applicationContext
    private val renderMutex = Mutex()
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            source.snapshot.collect { render() }
        }
        scope.launch {
            source.readState.collect { render() }
        }
        scope.launch {
            // The widget item limit lives in settings; a change must redraw
            // the widget without waiting for the next database emission. Skip
            // the initial value: the snapshot path already renders it.
            settings.drop(1).collect { render() }
        }
    }

    /** Reloads the source and redraws every widget instance for this provider. */
    suspend fun refresh() {
        source.refreshDisplay().join()
        render()
    }

    private suspend fun render() = renderMutex.withLock { renderLocked() }

    private fun renderLocked() {
        val display =
            when (source.readState.value) {
                SnapshotReadState.Loading -> WidgetDisplay.Loading
                SnapshotReadState.Failed -> WidgetDisplay.Failed
                SnapshotReadState.Loaded ->
                    WidgetDisplay.Loaded(
                        widgetState(
                            source.current(),
                            now = time.now(),
                            zone = time.zone(),
                            limit = settings.value.widgetMaxItems,
                        ),
                    )
            }
        val manager = AppWidgetManager.getInstance(appContext)
        val ids =
            manager.getAppWidgetIds(
                ComponentName(appContext, PillsWidgetProvider::class.java),
            )
        if (ids.isEmpty()) {
            cancelDailyRefresh()
            return
        }
        val views =
            PillsWidgetRemoteViews.build(
                appContext,
                display,
                timeFormatProvider(),
                time.zone(),
            )
        ids.forEach { id -> manager.updateAppWidget(id, views) }
        scheduleDailyRefresh()
    }

    /** Cancels the single widget refresh alarm, e.g. when the last widget is removed. */
    fun cancelDailyRefresh() {
        appContext.getSystemService(AlarmManager::class.java)?.cancel(dailyRefreshIntent())
    }

    private fun scheduleDailyRefresh() {
        val now = time.now()
        val zone = time.zone()
        val today = now.atZone(zone).toLocalDate()
        val graceEnd =
            today
                .atStartOfDay(zone)
                .plus(WIDGET_MISSED_GRACE_HOURS, ChronoUnit.HOURS)
                .toInstant()
        val next =
            if (now.isBefore(graceEnd)) {
                graceEnd
            } else {
                today.plusDays(1).atStartOfDay(zone).toInstant()
            }
        appContext
            .getSystemService(AlarmManager::class.java)
            ?.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                next.toEpochMilli(),
                dailyRefreshIntent(),
            )
    }

    private fun dailyRefreshIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            appContext,
            DAILY_REFRESH_REQUEST,
            Intent(appContext, PillsWidgetProvider::class.java)
                .setAction(PillsWidgetProvider.ACTION_DAY_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private companion object {
        const val DAILY_REFRESH_REQUEST = 390_001
    }
}
