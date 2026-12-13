package es.ishigooka.iforgor.ui.settings

import es.ishigooka.iforgor.domain.AlarmSettings

/**
 * The settings screen's editable values.
 *
 * The ring duration is edited in minutes while [AlarmSettings] stores seconds;
 * [toSettings] is the only conversion, and every value comes from a slider
 * bounded by the domain's own ranges.
 */
data class SettingsDraft(
    val graceMinutes: Int = 60,
    val ringTimeoutMinutes: Int = 15,
    val defaultSnoozeMinutes: Int = 10,
    val autoSnoozeBaseMinutes: Int = 10,
    val autoSnoozeMax: Int = 4,
) {
    fun toSettings(): AlarmSettings =
        AlarmSettings(
            graceMinutes = graceMinutes,
            ringTimeoutSeconds = ringTimeoutMinutes * 60,
            defaultSnoozeMinutes = defaultSnoozeMinutes,
            autoSnoozeBaseMinutes = autoSnoozeBaseMinutes,
            autoSnoozeMax = autoSnoozeMax,
        )

    companion object {
        fun from(settings: AlarmSettings): SettingsDraft =
            SettingsDraft(
                graceMinutes = settings.graceMinutes,
                ringTimeoutMinutes = settings.ringTimeoutSeconds / 60,
                defaultSnoozeMinutes = settings.defaultSnoozeMinutes,
                autoSnoozeBaseMinutes = settings.autoSnoozeBaseMinutes,
                autoSnoozeMax = settings.autoSnoozeMax,
            )
    }
}
