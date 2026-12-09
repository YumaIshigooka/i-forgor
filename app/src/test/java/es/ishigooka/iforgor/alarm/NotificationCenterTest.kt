package es.ishigooka.iforgor.alarm

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class NotificationCenterTest {
    @Test
    fun `per-dose missed actions use distinct request codes`() {
        val center = NotificationCenter(ApplicationProvider.getApplicationContext<Context>())

        assertNotEquals(
            center.missedActionRequest(doseId = 1, action = 0),
            center.missedActionRequest(doseId = 2, action = 0),
        )
        assertNotEquals(
            center.missedActionRequest(doseId = 1, action = 0),
            center.missedActionRequest(doseId = 1, action = 1),
        )
    }

    @Test
    fun `R10 the fallback notification is id 42 with per-dose actions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val center = NotificationCenter(context)
        center.createChannels()
        val pill = Pill(id = 2, name = "Aspirin")
        val dose =
            Dose(
                id = 7,
                ruleId = 1,
                pillId = pill.id,
                localDate = LocalDate.of(2026, 12, 7),
                scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
            )

        center.showRingFallback(listOf(dose), mapOf(pill.id to pill), snoozeMinutes = 10)

        val posted =
            shadowOf(context.getSystemService(NotificationManager::class.java))
                .getNotification(RingService.NOTIFICATION_ID)
        assertNotNull(posted)
        assertEquals(3, posted.actions.size)
        assertNotNull(posted.deleteIntent)
    }
}
