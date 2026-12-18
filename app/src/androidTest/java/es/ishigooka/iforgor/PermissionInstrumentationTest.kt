package es.ishigooka.iforgor

import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.targetApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class PermissionInstrumentationTest : InstrumentedAppTest() {
    @Test
    fun fullScreenIntentFollowsPlatformPermission() {
        val seeded =
            runBlocking {
                seedDose(name = "Aspirin", scheduledAt = Instant.now().plusSeconds(120))
            }
        val pill =
            targetApp.container.repository
                .current()
                .pills
                .single { it.id == seeded.pillId }
        val notifications = targetApp.container.notifications
        val manager = targetApp.getSystemService(NotificationManager::class.java)
        val fullScreenAllowed =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                manager.canUseFullScreenIntent()

        val ring =
            notifications.ringNotification(
                doses = listOf(seeded.dose),
                pills = mapOf(pill.id to pill),
                fullScreen = true,
                snoozeMinutes = 10,
                useSystemSound = false,
            )
        val plain =
            notifications.ringNotification(
                doses = listOf(seeded.dose),
                pills = mapOf(pill.id to pill),
                fullScreen = false,
                snoozeMinutes = 10,
                useSystemSound = false,
            )

        assertEquals(fullScreenAllowed, ring.fullScreenIntent != null)
        assertNull(plain.fullScreenIntent)
    }
}
