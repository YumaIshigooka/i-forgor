package es.ishigooka.iforgor.alarm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class DoseActionIntentsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `ring, missed and widget actions never share a pending intent identity`() {
        val ring = DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_TAKEN, longArrayOf(1, 2))
        val widget = DoseActionIntents.widgetTaken(context, 1L)
        val missed = DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_TAKEN, 1L, 0)

        assertNotEquals(ring, widget)
        assertNotEquals(ring, missed)
        assertNotEquals(widget, missed)
    }

    @Test
    fun `missed identity is per dose and per action`() {
        val taken = DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_TAKEN, 1L, 0)
        val skip = DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_SKIP, 1L, 1)
        val other = DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_TAKEN, 2L, 0)
        val highDose = DoseActionIntents.missed(context, AlarmActionReceiver.ACTION_TAKEN, 20_002L, 0)
        val highWidget = DoseActionIntents.widgetTaken(context, 20_002L)
        val dismissed = DoseActionIntents.missedDismissed(context, 1L)

        assertNotEquals(taken, skip)
        assertNotEquals(taken, other)
        assertNotEquals(highDose, highWidget)
        assertNotEquals(taken, dismissed)
        assertEquals(AlarmActionReceiver.ACTION_MISSED_DISMISSED, shadowOf(dismissed).savedIntent.action)
    }

    @Test
    fun `a widget action carries the dose id and a distinct data identity`() {
        val pending = DoseActionIntents.widgetTaken(context, 7L)

        val intent = shadowOf(pending).savedIntent
        assertEquals(AlarmActionReceiver.ACTION_TAKEN, intent.action)
        assertEquals(7L, intent.getLongArrayExtra(AlarmActionReceiver.EXTRA_DOSE_IDS)?.single())
        assertNotNull(intent.data)
    }

    @Test
    fun `the same action request is stable`() {
        assertEquals(
            DoseActionIntents.widgetTaken(context, 7L),
            DoseActionIntents.widgetTaken(context, 7L),
        )
        assertEquals(
            DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_TAKEN, longArrayOf(1, 2)),
            DoseActionIntents.ring(context, AlarmActionReceiver.ACTION_TAKEN, longArrayOf(1, 2)),
        )
    }
}
