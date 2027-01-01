package es.ishigooka.iforgor.alarm

import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class RingServiceTest {
    private lateinit var app: IForgorApp
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.container.db.writableDatabase.apply {
            execSQL("DELETE FROM doses")
            execSQL("DELETE FROM day_overrides")
            execSQL("DELETE FROM alarm_rules")
            execSQL("DELETE FROM pills")
        }
        runBlocking { app.container.repository.refresh() }
    }

    private fun seedDose(
        soundPath: String?,
        ringStyle: RingStyle = RingStyle.NOTIFICATION,
    ): Dose =
        runBlocking {
            val repository = app.container.repository
            val pillId =
                repository.savePill(
                    Pill(name = "Aspirin", soundPath = soundPath, ringStyle = ringStyle),
                    listOf(AlarmRule(defaultTime = LocalTime.of(8, 0), startDate = now.atZone(zone).toLocalDate())),
                )
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == pillId }
            requireNotNull(repository.ensureDose(rule, now, zone))
        }

    private fun postedNotification() =
        shadowOf(app.getSystemService(NotificationManager::class.java))
            .getNotification(RingService.NOTIFICATION_ID)

    @Test
    fun `H4 the first foreground notification is the full-screen ring notification`() {
        val dose = seedDose("file:///definitely/not/a/sound.mp3", RingStyle.FULL_SCREEN)
        val controller = Robolectric.buildService(RingService::class.java).create()
        val intent =
            Intent(app, RingService::class.java)
                .putExtra(RingService.EXTRA_DOSE_IDS, longArrayOf(dose.id))

        controller.get().onStartCommand(intent, 0, 0)
        shadowOf(Looper.getMainLooper()).idle()

        val shadowService = shadowOf(controller.get())
        val foreground = shadowService.lastForegroundNotification
        assertNotNull(foreground)
        assertEquals(RingService.NOTIFICATION_ID, shadowService.lastForegroundNotificationId)
        // Updating an already-posted id is not a full-screen launch; the first
        // foreground notification must already be the ring notification.
        assertEquals(3, foreground.actions.size)
        assertNotNull(foreground.fullScreenIntent)
        assertNotNull(postedNotification()?.fullScreenIntent)
        controller.destroy()
    }

    @Test
    fun `H6 a rejected foreground start keeps the fallback notification after destroy`() =
        runBlocking {
            val dose = seedDose("/sounds/aspirin.mp3")
            val controller = Robolectric.buildService(RingService::class.java).create()

            controller.get().onForegroundStartRejected(listOf(dose.id))
            withTimeout(5_000) {
                while (postedNotification() == null) delay(10)
            }
            controller.destroy()

            assertNotNull(postedNotification())
        }

    @Test
    fun `H2 a missing sound file falls back to the system-sound channel`() {
        val dose = seedDose("file:///definitely/not/a/sound.mp3")
        val controller = Robolectric.buildService(RingService::class.java).create()
        val intent =
            Intent(app, RingService::class.java)
                .putExtra(RingService.EXTRA_DOSE_IDS, longArrayOf(dose.id))

        controller.get().onStartCommand(intent, 0, 0)
        shadowOf(Looper.getMainLooper()).idle()

        val posted = postedNotification()
        assertNotNull(posted)
        assertEquals("ring_fallback", posted.channelId)
        controller.destroy()
    }

    @Test
    fun `an asynchronous sound failure falls back to the system-sound channel`() {
        val soundPath = "file:///music/broken.mp3"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(soundPath)),
            ShadowMediaPlayer.MediaInfo(1_000, 0),
        )
        var created: ShadowMediaPlayer? = null
        ShadowMediaPlayer.setCreateListener { _, shadow -> created = shadow }
        try {
            val dose = seedDose(soundPath)
            val controller = Robolectric.buildService(RingService::class.java).create()
            val intent =
                Intent(app, RingService::class.java)
                    .putExtra(RingService.EXTRA_DOSE_IDS, longArrayOf(dose.id))

            controller.get().onStartCommand(intent, 0, 0)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("ring", postedNotification().channelId)

            requireNotNull(created).invokeErrorListener(1, 0)
            shadowOf(Looper.getMainLooper()).idle()

            val fallback = postedNotification()
            assertNotNull(fallback)
            assertEquals("ring_fallback", fallback.channelId)
            controller.destroy()
        } finally {
            ShadowMediaPlayer.setCreateListener(null)
            ShadowMediaPlayer.resetStaticState()
        }
    }
}
