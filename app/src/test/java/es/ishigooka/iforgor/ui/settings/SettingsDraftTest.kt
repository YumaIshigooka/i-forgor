package es.ishigooka.iforgor.ui.settings

import es.ishigooka.iforgor.domain.AlarmSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsDraftTest {
    @Test
    fun `the defaults round-trip unchanged`() {
        assertEquals(AlarmSettings(), SettingsDraft.from(AlarmSettings()).toSettings())
    }

    @Test
    fun `the ring duration converts minutes to seconds at both bounds`() {
        assertEquals(
            600,
            SettingsDraft.from(AlarmSettings(ringTimeoutSeconds = 600)).toSettings().ringTimeoutSeconds,
        )
        assertEquals(
            1800,
            SettingsDraft.from(AlarmSettings(ringTimeoutSeconds = 1800)).toSettings().ringTimeoutSeconds,
        )
    }

    @Test
    fun `editing one value leaves the others alone`() {
        val updated =
            SettingsDraft
                .from(AlarmSettings())
                .copy(graceMinutes = 5, autoSnoozeMax = 0)
                .toSettings()

        assertEquals(5, updated.graceMinutes)
        assertEquals(0, updated.autoSnoozeMax)
        assertEquals(900, updated.ringTimeoutSeconds)
        assertEquals(10, updated.defaultSnoozeMinutes)
        assertEquals(10, updated.autoSnoozeBaseMinutes)
    }
}
