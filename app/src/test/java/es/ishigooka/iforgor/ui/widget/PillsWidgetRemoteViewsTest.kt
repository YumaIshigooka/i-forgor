package es.ishigooka.iforgor.ui.widget

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import es.ishigooka.iforgor.ui.common.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillsWidgetRemoteViewsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val timeFormat = TimeFormat(is24Hour = true, locale = Locale.US)
    private val zone: ZoneId = ZoneId.of("UTC")

    private fun apply(display: WidgetDisplay): View =
        PillsWidgetRemoteViews
            .build(context, display, timeFormat, zone)
            .apply(context, FrameLayout(context))

    private fun dose(
        name: String?,
        tag: WidgetDoseTag = WidgetDoseTag.UPCOMING,
    ): WidgetDose =
        WidgetDose(
            pillName = name,
            dueAt = Instant.parse("2026-12-18T07:00:00Z"),
            tag = tag,
        )

    private fun rows(view: View): LinearLayout = view.findViewById(R.id.widget_rows)

    private fun tag(row: View): String = row.findViewById<TextView>(R.id.widget_tag).text.toString()

    @Test
    fun `two doses render two rows with a fixed date and time label`() {
        val view =
            apply(
                WidgetDisplay.Loaded(
                    WidgetState(listOf(dose("Aspirin"), dose("Vitamin D"))),
                ),
            )

        assertEquals(2, rows(view).childCount)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_message).visibility)
        assertEquals(
            context.getString(R.string.widget_title),
            view.findViewById<TextView>(R.id.widget_title).text.toString(),
        )
        val first = rows(view).getChildAt(0)
        assertEquals("Aspirin", first.findViewById<TextView>(R.id.widget_pill).text.toString())
        assertEquals("Dec 18, 2026 07:00", first.findViewById<TextView>(R.id.widget_time).text.toString())
        assertEquals("Upcoming", tag(first))
        assertEquals(
            "Vitamin D",
            rows(view)
                .getChildAt(1)
                .findViewById<TextView>(R.id.widget_pill)
                .text
                .toString(),
        )
    }

    @Test
    fun `rows carry their upcoming snoozed or missed tag`() {
        val view =
            apply(
                WidgetDisplay.Loaded(
                    WidgetState(
                        listOf(
                            dose("Aspirin", WidgetDoseTag.UPCOMING),
                            dose("Aspirin", WidgetDoseTag.SNOOZED),
                            dose("Aspirin", WidgetDoseTag.MISSED),
                        ),
                    ),
                ),
            )

        assertEquals(listOf("Upcoming", "Snoozed", "Missed"), (0 until 3).map { tag(rows(view).getChildAt(it)) })
    }

    @Test
    fun `the row count follows the state list`() {
        val state =
            widgetState(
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
                ),
                now = Instant.parse("2026-12-18T06:00:00Z"),
                zone = zone,
                limit = 3,
            )

        val view = apply(WidgetDisplay.Loaded(state))

        assertEquals(3, rows(view).childCount)
    }

    @Test
    fun `an empty loaded state shows the empty message and no rows`() {
        val view = apply(WidgetDisplay.Loaded(WidgetState(emptyList())))

        assertEquals(0, rows(view).childCount)
        assertEquals(
            context.getString(R.string.widget_empty),
            view.findViewById<TextView>(R.id.widget_message).text.toString(),
        )
    }

    @Test
    fun `loading and failed displays are distinct`() {
        val loading = apply(WidgetDisplay.Loading)
        assertEquals(
            context.getString(R.string.widget_loading),
            loading.findViewById<TextView>(R.id.widget_message).text.toString(),
        )

        val failed = apply(WidgetDisplay.Failed)
        assertEquals(
            context.getString(R.string.widget_load_failed),
            failed.findViewById<TextView>(R.id.widget_message).text.toString(),
        )
    }

    @Test
    fun `an unknown pill falls back to the generic label`() {
        val view = apply(WidgetDisplay.Loaded(WidgetState(listOf(dose(null)))))

        assertEquals(
            context.getString(R.string.widget_unknown_pill),
            rows(view)
                .getChildAt(0)
                .findViewById<TextView>(R.id.widget_pill)
                .text
                .toString(),
        )
    }
}
