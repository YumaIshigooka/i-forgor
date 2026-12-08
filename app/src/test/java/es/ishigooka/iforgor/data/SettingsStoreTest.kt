package es.ishigooka.iforgor.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import es.ishigooka.iforgor.domain.AlarmSettings
import org.junit.Assert.assertEquals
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

        val custom = AlarmSettings(
            graceMinutes = 30,
            ringTimeoutSeconds = 600,
            defaultSnoozeMinutes = 15,
            autoSnoozeBaseMinutes = 10,
            autoSnoozeMax = 3,
        )
        store.update(custom)
        assertEquals(custom, store.settings.value)

        val reloaded = SettingsStore(context)
        assertEquals(custom, reloaded.settings.value)
    }
}
