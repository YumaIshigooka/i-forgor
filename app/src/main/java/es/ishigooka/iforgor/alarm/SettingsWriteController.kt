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

/** What the app-scoped settings writer is doing. */
sealed interface SettingsWriteState {
    data object Idle : SettingsWriteState

    data object Running : SettingsWriteState

    data object Saved : SettingsWriteState

    data class SavedNotArmed(
        val cause: Throwable,
    ) : SettingsWriteState

    data class Failed(
        val cause: Throwable,
    ) : SettingsWriteState
}

/**
 * Persists and reconciles settings in the application scope, so closing the
 * screen cannot cancel the pass between the store write and the re-arm.
 */
class SettingsWriteController(
    private val updater: SettingsUpdater,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<SettingsWriteState>(SettingsWriteState.Idle)
    val state: StateFlow<SettingsWriteState> = _state.asStateFlow()

    fun save(settings: AlarmSettings) {
        if (_state.value is SettingsWriteState.Running) return
        _state.value = SettingsWriteState.Running
        scope.launch {
            _state.value =
                when (val outcome = updater.updateSettings(settings)) {
                    SettingsOutcome.Saved -> SettingsWriteState.Saved
                    is SettingsOutcome.SavedNotArmed -> SettingsWriteState.SavedNotArmed(outcome.cause)
                    is SettingsOutcome.Failed -> SettingsWriteState.Failed(outcome.cause)
                }
        }
    }

    fun consume() {
        if (_state.value !is SettingsWriteState.Running) _state.value = SettingsWriteState.Idle
    }
}
