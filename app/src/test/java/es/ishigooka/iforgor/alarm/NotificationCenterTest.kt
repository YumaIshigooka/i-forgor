package es.ishigooka.iforgor.alarm

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
    private fun pill(
        id: Long,
        name: String,
    ): Pill = Pill(id = id, name = name)

    private fun dose(
        id: Long,
        pillId: Long,
    ): Dose =
        Dose(
            id = id,
            ruleId = id,
            pillId = pillId,
            localDate = LocalDate.of(2026, 12, 7),
            scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
        )

    private fun notifications(context: Context): List<Notification> =
        shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private fun isSummary(notification: Notification): Boolean =
        notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    @Test
    fun `H5 missed notifications share a visible group summary`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val center = NotificationCenter(context)
        center.createChannels()

        center.showMissed(dose(id = 7, pillId = 2), pill(id = 2, name = "Aspirin"))
        center.showMissed(dose(id = 8, pillId = 3), pill(id = 3, name = "Metformin"))

        val posted = notifications(context)
        val summary = posted.single(::isSummary)
        assertEquals("Missed doses", summary.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals(2, posted.count { it.group == "missed" && !isSummary(it) })
        assertTrue(posted.filter { it.group == "missed" && !isSummary(it) }.all { it.deleteIntent != null })
    }

    @Test
    fun `missed notifications expose their dose ids`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val center = NotificationCenter(context)
        center.createChannels()
        center.showMissed(dose(id = 7, pillId = 2), pill(id = 2, name = "Aspirin"))
        center.showMissed(dose(id = 8, pillId = 3), pill(id = 3, name = "Metformin"))

        assertEquals(setOf(7L, 8L), center.activeMissedDoseIds())
    }

    @Test
    fun `a custom-sound ring keeps full-screen alert behavior`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val center = NotificationCenter(context)
        val pill = Pill(id = 2, name = "Aspirin")
        val dose =
            Dose(
                id = 7,
                ruleId = 1,
                pillId = pill.id,
                localDate = LocalDate.of(2026, 12, 7),
                scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
            )

        val notification =
            center.ringNotification(
                doses = listOf(dose),
                pills = mapOf(pill.id to pill),
                fullScreen = true,
                snoozeMinutes = 10,
                useSystemSound = false,
            )

        assertEquals(Notification.GROUP_ALERT_ALL, notification.groupAlertBehavior)
        assertNotNull(notification.fullScreenIntent)
    }

    @Test
    fun `H5 the summary is removed with the last missed child`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val center = NotificationCenter(context)
        center.createChannels()
        center.showMissed(dose(id = 7, pillId = 2), pill(id = 2, name = "Aspirin"))
        center.showMissed(dose(id = 8, pillId = 3), pill(id = 3, name = "Metformin"))

        center.cancelMissed(longArrayOf(7))
        assertTrue(notifications(context).any(::isSummary))

        center.cancelMissed(longArrayOf(8))
        assertFalse(notifications(context).any(::isSummary))
        assertTrue(notifications(context).isEmpty())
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
