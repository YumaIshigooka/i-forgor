package es.ishigooka.iforgor.ui.settings

import es.ishigooka.iforgor.domain.AlarmSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsDraftTest {
    @Test
    fun `from maps every field`() {
        val settings =
            AlarmSettings(
                graceMinutes = 5,
                ringTimeoutSeconds = 1800,
                defaultSnoozeMinutes = 30,
                autoSnoozeBaseMinutes = 45,
                autoSnoozeMax = 1,
                widgetMaxItems = 4,
            )

        val draft = SettingsDraft.from(settings)

        assertEquals(5, draft.graceMinutes)
        assertEquals(30, draft.ringTimeoutMinutes)
        assertEquals(30, draft.defaultSnoozeMinutes)
        assertEquals(45, draft.autoSnoozeBaseMinutes)
        assertEquals(1, draft.autoSnoozeMax)
        assertEquals(4, draft.widgetMaxItems)
        assertEquals(settings, draft.toSettings())
    }

    @Test
    fun `the ring range and seconds stay in step`() {
        assertEquals(10..30, AlarmSettings.RING_TIMEOUT_MINUTES)
        assertEquals(600, AlarmSettings.RING_TIMEOUT_MINUTES.first * 60)
        assertEquals(1800, AlarmSettings.RING_TIMEOUT_MINUTES.last * 60)
    }

    @Test
    fun `a non-minute ring timeout is rejected by the model`() {
        assertThrows(IllegalArgumentException::class.java) {
            AlarmSettings(ringTimeoutSeconds = 615)
        }
    }

    @Test
    fun `editing the draft leaves the other fields alone`() {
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
        assertEquals(AlarmSettings.DEFAULT_WIDGET_MAX_ITEMS, updated.widgetMaxItems)
    }
}
