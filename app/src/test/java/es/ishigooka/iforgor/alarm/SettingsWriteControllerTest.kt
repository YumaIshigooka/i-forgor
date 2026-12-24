package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.AlarmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsWriteControllerTest {
    private class FakeUpdater(
        private val outcome: SettingsOutcome,
    ) : SettingsUpdater {
        var written: AlarmSettings? = null

        override suspend fun updateSettings(settings: AlarmSettings): SettingsOutcome {
            written = settings
            return outcome
        }
    }

    private fun controller(updater: SettingsUpdater) =
        SettingsWriteController(updater, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun `a saved write publishes Saved with the settings it passed through`() {
        val updater = FakeUpdater(SettingsOutcome.Saved)
        val controller = controller(updater)
        val settings = AlarmSettings(graceMinutes = 5)

        controller.save(settings)

        assertEquals(settings, updater.written)
        assertEquals(
            SettingsWriteState(outcome = SettingsOutcome.Saved),
            controller.state.value,
        )
    }

    @Test
    fun `a reconcile failure keeps its cause`() {
        val cause = IllegalStateException("alarms")
        val controller = controller(FakeUpdater(SettingsOutcome.SavedNotArmed(cause)))

        controller.save(AlarmSettings())

        assertEquals(
            SettingsWriteState(outcome = SettingsOutcome.SavedNotArmed(cause)),
            controller.state.value,
        )
    }

    @Test
    fun `a failed write publishes Failed`() {
        val cause = IllegalArgumentException("bad")
        val controller = controller(FakeUpdater(SettingsOutcome.Failed(cause)))

        controller.save(AlarmSettings())

        assertEquals(
            SettingsWriteState(outcome = SettingsOutcome.Failed(cause)),
            controller.state.value,
        )
    }

    @Test
    fun `consume drops a finished outcome`() {
        val controller = controller(FakeUpdater(SettingsOutcome.Saved))
        controller.save(AlarmSettings())

        controller.consume()

        assertEquals(SettingsWriteState(), controller.state.value)
    }
}
