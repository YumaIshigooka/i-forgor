package es.ishigooka.iforgor.ui.settings

import es.ishigooka.iforgor.domain.AlarmSettings

/**
 * The settings screen's editable values.
 *
 * The ring duration is edited in minutes while [AlarmSettings] stores whole
 * minutes of seconds; [toSettings] is the only conversion.
 */
data class SettingsDraft(
    val graceMinutes: Int,
    val ringTimeoutMinutes: Int,
    val defaultSnoozeMinutes: Int,
    val autoSnoozeBaseMinutes: Int,
    val autoSnoozeMax: Int,
    val widgetMaxItems: Int,
) {
    fun toSettings(): AlarmSettings =
        AlarmSettings(
            graceMinutes = graceMinutes,
            ringTimeoutSeconds = ringTimeoutMinutes * 60,
            defaultSnoozeMinutes = defaultSnoozeMinutes,
            autoSnoozeBaseMinutes = autoSnoozeBaseMinutes,
            autoSnoozeMax = autoSnoozeMax,
            widgetMaxItems = widgetMaxItems,
        )

    companion object {
        fun from(settings: AlarmSettings): SettingsDraft =
            SettingsDraft(
                graceMinutes = settings.graceMinutes,
                ringTimeoutMinutes = settings.ringTimeoutSeconds / 60,
                defaultSnoozeMinutes = settings.defaultSnoozeMinutes,
                autoSnoozeBaseMinutes = settings.autoSnoozeBaseMinutes,
                autoSnoozeMax = settings.autoSnoozeMax,
                widgetMaxItems = settings.widgetMaxItems,
            )
    }
}
