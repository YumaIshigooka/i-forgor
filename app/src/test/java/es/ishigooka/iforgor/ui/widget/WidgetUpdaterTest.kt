package es.ishigooka.iforgor.ui.widget

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.data.SnapshotReadState
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.common.TimeFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppWidgetManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26], application = Application::class)
class WidgetUpdaterTest {
    private class FakeSource : SnapshotSource {
        val snapshots = MutableStateFlow(Snapshot())
        val readStates = MutableStateFlow(SnapshotReadState.Loading)
        var refreshFailure: Throwable? = null

        override val snapshot: StateFlow<Snapshot> = snapshots

        override val readState: StateFlow<SnapshotReadState> = readStates

        override fun current(): Snapshot = snapshots.value

        override suspend fun refresh() {
            refreshFailure?.let { throw it }
            readStates.value = SnapshotReadState.Loaded
        }

        override fun refreshDisplay() =
            CoroutineScope(Dispatchers.Unconfined).launch {
                readStates.value =
                    if (refreshFailure != null) {
                        SnapshotReadState.Failed
                    } else {
                        SnapshotReadState.Loaded
                    }
            }
    }

    private lateinit var context: Context
    private lateinit var shadow: ShadowAppWidgetManager
    private lateinit var source: FakeSource
    private lateinit var updater: WidgetUpdater
    private val settingsFlow = MutableStateFlow(AlarmSettings())
    private var widgetId = 0
    private var now: Instant = Instant.parse("2026-12-18T06:00:00Z")
    private val zone: ZoneId = ZoneId.of("UTC")
    private val timeFormat = TimeFormat(is24Hour = true, locale = Locale.US)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadow = shadowOf(AppWidgetManager.getInstance(context)) as ShadowAppWidgetManager
        widgetId = shadow.createWidget(PillsWidgetProvider::class.java, R.layout.widget_pills)
        source = FakeSource()
        updater =
            WidgetUpdater(
                context = context,
                source = source,
                scope = CoroutineScope(Dispatchers.Unconfined),
                settings = settingsFlow,
                time = AppTime(nowProvider = { now }, zoneProvider = { zone }),
                timeFormatProvider = { timeFormat },
            )
    }

    private fun snapshotWithAspirin(): Snapshot =
        Snapshot(
            pills = listOf(Pill(id = 1L, name = "Aspirin")),
            doses =
                listOf(
                    Dose(
                        id = 7L,
                        ruleId = 1L,
                        pillId = 1L,
                        localDate = LocalDate.of(2026, 12, 18),
                        scheduledAt = Instant.parse("2026-12-18T07:00:00Z"),
                    ),
                ),
        )

    private fun snapshotWithThreeDoses(): Snapshot =
        Snapshot(
            pills = listOf(Pill(id = 1L, name = "Aspirin")),
            doses =
                (1L..3L).map { id ->
                    Dose(
                        id = id,
                        ruleId = id,
                        pillId = 1L,
                        localDate = LocalDate.of(2026, 12, 18),
                        scheduledAt = Instant.parse("2026-12-18T07:00:00Z"),
                    )
                },
        )

    private fun rowCount(): Int =
        (
            shadow.getViewFor(widgetId)?.findViewById<View>(R.id.widget_rows)
                as? android.widget.LinearLayout
        )?.childCount ?: -1

    private fun firstPillText(): String? =
        shadow
            .getViewFor(widgetId)
            ?.findViewById<View>(R.id.widget_rows)
            ?.let { rows ->
                (rows as android.widget.LinearLayout).getChildAt(0)
            }?.findViewById<TextView>(R.id.widget_pill)
            ?.text
            ?.toString()

    private fun messageText(): String? =
        shadow
            .getViewFor(widgetId)
            ?.findViewById<TextView>(R.id.widget_message)
            ?.text
            ?.toString()

    @Test
    fun `refresh loads and renders the next dose`() =
        runBlocking {
            source.snapshots.value = snapshotWithAspirin()

            updater.refresh()

            assertEquals("Aspirin", firstPillText())
        }

    @Test
    fun `a snapshot emission after load updates the widget`() {
        updater.start()

        source.readStates.value = SnapshotReadState.Loaded
        source.snapshots.value = snapshotWithAspirin()

        assertEquals("Aspirin", firstPillText())
    }

    @Test
    fun `changing the widget item limit redraws the widget`() {
        source.readStates.value = SnapshotReadState.Loaded
        source.snapshots.value = snapshotWithThreeDoses()

        updater.start()
        assertEquals(2, rowCount())

        settingsFlow.value = AlarmSettings(widgetMaxItems = 3)

        assertEquals(3, rowCount())
    }

    @Test
    fun `refresh schedules the next local-midnight widget refresh`() =
        runBlocking {
            source.snapshots.value = snapshotWithAspirin()

            updater.refresh()

            assertEquals(Instant.parse("2026-12-19T00:00:00Z").toEpochMilli(), scheduledRefresh())
        }

    @Test
    fun `refresh schedules the missed-grace boundary after midnight`() =
        runBlocking {
            now = Instant.parse("2026-12-18T01:00:00Z")
            source.snapshots.value = snapshotWithAspirin()

            updater.refresh()

            assertEquals(Instant.parse("2026-12-18T03:00:00Z").toEpochMilli(), scheduledRefresh())
        }

    private fun scheduledRefresh(): Long =
        shadowOf(context.getSystemService(AlarmManager::class.java))
            .scheduledAlarms
            .single {
                shadowOf(it.operation).savedIntent.action == PillsWidgetProvider.ACTION_DAY_REFRESH
            }.triggerAtTime

    @Test
    fun `a not-yet-loaded source keeps the loading layout`() {
        assertEquals(
            context.getString(R.string.widget_loading),
            messageText(),
        )
    }

    @Test
    fun `a failed refresh shows the error state, not an empty schedule`() =
        runBlocking {
            source.refreshFailure = IllegalStateException("db")

            updater.refresh()

            assertEquals(
                context.getString(R.string.widget_load_failed),
                messageText(),
            )
        }
}
