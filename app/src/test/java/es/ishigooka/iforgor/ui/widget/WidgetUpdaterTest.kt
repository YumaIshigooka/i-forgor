package es.ishigooka.iforgor.ui.widget

import android.appwidget.AppWidgetManager
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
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
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class WidgetUpdaterTest {
    private lateinit var app: IForgorApp
    private lateinit var shadow: ShadowAppWidgetManager
    private var widgetId = 0

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadow =
            shadowOf(AppWidgetManager.getInstance(app)) as ShadowAppWidgetManager
        widgetId = shadow.createWidget(PillsWidgetProvider::class.java, R.layout.widget_pills)
    }

    private fun awaitPill(expected: String): String {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val text =
                shadow
                    .getViewFor(widgetId)
                    ?.findViewById<TextView>(R.id.widget_pill_1)
                    ?.text
                    ?.toString()
            if (text == expected) return text
            Thread.sleep(25)
        }
        return ""
    }

    @Test
    fun `no pending doses renders the empty state`() {
        app.container.widgets.updateNow()

        val view = requireNotNull(shadow.getViewFor(widgetId))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_empty).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_row_1).visibility)
    }

    @Test
    fun `a schedule write updates the widget from the snapshot`() =
        runBlocking {
            val repository = app.container.repository
            repository.savePill(
                Pill(name = "Aspirin"),
                listOf(AlarmRule(defaultTime = LocalTime.of(8, 0))),
            )
            repository.refresh()
            val rule = repository.current().rules.single()
            repository.ensureDose(rule, Instant.now(), ZoneId.systemDefault())

            assertEquals("Aspirin", awaitPill("Aspirin"))
        }
}
