package es.ishigooka.iforgor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class SettingsStoreTest {
    @Test
    fun `P9 settings round-trip and survive a new instance`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val store = SettingsStore(context)
        assertEquals(AlarmSettings(), store.settings.value)

        val custom =
            AlarmSettings(
                graceMinutes = 30,
                ringTimeoutSeconds = 600,
                defaultSnoozeMinutes = 15,
                autoSnoozeBaseMinutes = 10,
                autoSnoozeMax = 3,
                widgetMaxItems = 4,
            )
        store.update(custom)
        assertEquals(custom, store.settings.value)

        val reloaded = SettingsStore(context)
        assertEquals(custom, reloaded.settings.value)
    }

    @Test
    fun `P25 a non-minute stored timeout is normalized`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteSharedPreferences("alarm_settings")
        try {
            context
                .getSharedPreferences("alarm_settings", Context.MODE_PRIVATE)
                .edit()
                .putInt("ring_timeout_seconds", 615)
                .commit()

            assertEquals(600, SettingsStore(context).settings.value.ringTimeoutSeconds)
        } finally {
            context.deleteSharedPreferences("alarm_settings")
        }
    }

    @Test
    fun `P25 settings bounds are shared and corrupted values clamp`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteSharedPreferences("alarm_settings")
        try {
            context
                .getSharedPreferences("alarm_settings", Context.MODE_PRIVATE)
                .edit()
                .putInt("grace_minutes", 999)
                .putInt("ring_timeout_seconds", 7200)
                .putInt("default_snooze_minutes", 0)
                .putInt("auto_snooze_base_minutes", 0)
                .putInt("auto_snooze_max", 99)
                .putInt("widget_max_items", 99)
                .commit()

            val readBack = SettingsStore(context).settings.value
            assertEquals(240, readBack.graceMinutes)
            assertEquals(1800, readBack.ringTimeoutSeconds)
            assertEquals(1, readBack.defaultSnoozeMinutes)
            assertEquals(1, readBack.autoSnoozeBaseMinutes)
            assertEquals(10, readBack.autoSnoozeMax)
            assertEquals(5, readBack.widgetMaxItems)

            assertThrows(IllegalArgumentException::class.java) {
                AlarmSettings(graceMinutes = 999)
            }
            assertThrows(IllegalArgumentException::class.java) {
                AlarmSettings(ringTimeoutSeconds = 7200)
            }
            assertThrows(IllegalArgumentException::class.java) {
                AlarmSettings(widgetMaxItems = 0)
            }
        } finally {
            context.deleteSharedPreferences("alarm_settings")
        }
    }
}
