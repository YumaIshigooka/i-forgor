package es.ishigooka.iforgor.ui.widget

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class PillsWidgetRemoteViewsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun apply(state: WidgetState): View =
        PillsWidgetRemoteViews.build(context, state).apply(context, FrameLayout(context))

    private fun dose(
        id: Long,
        name: String?,
    ): WidgetDose = WidgetDose(doseId = id, pillName = name, dueAt = Instant.now())

    @Test
    fun `two doses render both rows and hide the empty state`() {
        val view = apply(WidgetState(listOf(dose(1L, "Aspirin"), dose(2L, "Vitamin D"))))

        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_row_1).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_row_2).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_empty).visibility)
        assertEquals("Aspirin", view.findViewById<TextView>(R.id.widget_pill_1).text.toString())
        assertEquals("Vitamin D", view.findViewById<TextView>(R.id.widget_pill_2).text.toString())
        val button = view.findViewById<Button>(R.id.widget_take_1)
        assertEquals("Taken", button.text.toString())
        assertTrue(button.contentDescription.toString().contains("Aspirin"))
    }

    @Test
    fun `one dose hides the second row`() {
        val view = apply(WidgetState(listOf(dose(1L, "Aspirin"))))

        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_row_1).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_row_2).visibility)
    }

    @Test
    fun `an empty state hides both rows`() {
        val view = apply(WidgetState(emptyList()))

        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_row_1).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_row_2).visibility)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_empty).visibility)
    }

    @Test
    fun `an unknown pill falls back to the generic label`() {
        val view = apply(WidgetState(listOf(dose(1L, null))))

        assertEquals(
            context.getString(R.string.widget_unknown_pill),
            view.findViewById<TextView>(R.id.widget_pill_1).text.toString(),
        )
    }
}
