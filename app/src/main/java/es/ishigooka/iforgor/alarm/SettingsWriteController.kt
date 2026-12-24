package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.AlarmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The result of persisting and re-arming new global settings. */
sealed interface SettingsOutcome {
    data object Saved : SettingsOutcome

    /** The preferences are stored, but the alarm pass failed; retrying is safe. */
    data class SavedNotArmed(
        val cause: Throwable,
    ) : SettingsOutcome

    /** Nothing was stored. */
    data class Failed(
        val cause: Throwable,
    ) : SettingsOutcome
}

/** The settings write surface; implemented by [AlarmRuntime]. */
fun interface SettingsUpdater {
    suspend fun updateSettings(settings: AlarmSettings): SettingsOutcome
}

/** What the app-scoped settings writer is doing, over the writer's own result. */
data class SettingsWriteState(
    val running: Boolean = false,
    val outcome: SettingsOutcome? = null,
)

/**
 * Persists and reconciles settings in the application scope, so closing the
 * screen cannot cancel the pass between the store write and the re-arm.
 */
class SettingsWriteController(
    private val updater: SettingsUpdater,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SettingsWriteState())
    val state: StateFlow<SettingsWriteState> = _state.asStateFlow()

    fun save(settings: AlarmSettings) {
        if (_state.value.running) return
        _state.value = SettingsWriteState(running = true)
        scope.launch {
            _state.value = SettingsWriteState(outcome = updater.updateSettings(settings))
        }
    }

    fun consume() {
        if (!_state.value.running) _state.value = SettingsWriteState()
    }
}
