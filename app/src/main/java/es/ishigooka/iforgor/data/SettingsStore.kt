package es.ishigooka.iforgor.data

import android.content.Context
import androidx.core.content.edit
import es.ishigooka.iforgor.domain.AlarmSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Global alarm settings backed by SharedPreferences. Values are clamped on
 * read so a corrupted or out-of-range preference cannot break scheduling.
 */
class SettingsStore(
    context: Context,
) {
    private val prefs =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AlarmSettings> = _settings.asStateFlow()

    fun update(value: AlarmSettings) {
        prefs.edit {
            putInt(KEY_GRACE, value.graceMinutes)
            putInt(KEY_RING_TIMEOUT, value.ringTimeoutSeconds)
            putInt(KEY_SNOOZE, value.defaultSnoozeMinutes)
            putInt(KEY_AUTO_BASE, value.autoSnoozeBaseMinutes)
            putInt(KEY_AUTO_MAX, value.autoSnoozeMax)
            putInt(KEY_WIDGET_MAX, value.widgetMaxItems)
        }
        _settings.value = value
    }

    private fun read(): AlarmSettings =
        AlarmSettings(
            graceMinutes =
                prefs
                    .getInt(KEY_GRACE, 60)
                    .coerceIn(AlarmSettings.GRACE_MINUTES),
            ringTimeoutSeconds =
                prefs
                    .getInt(KEY_RING_TIMEOUT, 900)
                    .coerceIn(AlarmSettings.RING_TIMEOUT_SECONDS)
                    .let { it - it % 60 },
            defaultSnoozeMinutes =
                prefs
                    .getInt(KEY_SNOOZE, 10)
                    .coerceIn(AlarmSettings.DEFAULT_SNOOZE_MINUTES),
            autoSnoozeBaseMinutes =
                prefs
                    .getInt(KEY_AUTO_BASE, 10)
                    .coerceIn(AlarmSettings.AUTO_SNOOZE_BASE_MINUTES),
            autoSnoozeMax =
                prefs
                    .getInt(KEY_AUTO_MAX, 4)
                    .coerceIn(AlarmSettings.AUTO_SNOOZE_MAX),
            widgetMaxItems =
                prefs
                    .getInt(KEY_WIDGET_MAX, AlarmSettings.DEFAULT_WIDGET_MAX_ITEMS)
                    .coerceIn(AlarmSettings.WIDGET_MAX_ITEMS),
        )

    companion object {
        private const val PREFS_NAME = "alarm_settings"
        private const val KEY_GRACE = "grace_minutes"
        private const val KEY_RING_TIMEOUT = "ring_timeout_seconds"
        private const val KEY_SNOOZE = "default_snooze_minutes"
        private const val KEY_AUTO_BASE = "auto_snooze_base_minutes"
        private const val KEY_AUTO_MAX = "auto_snooze_max"
        private const val KEY_WIDGET_MAX = "widget_max_items"
    }
}
