package es.ishigooka.iforgor.domain

/**
 * Global alarm/snooze settings. Defaults come from docs/alarm-policy.md.
 *
 * Per-pill overrides (ring style, sound) live on [Pill], not here.
 */
data class AlarmSettings(
    val graceMinutes: Int = 60,
    val ringTimeoutSeconds: Int = 900,
    val defaultSnoozeMinutes: Int = 10,
    val autoSnoozeBaseMinutes: Int = 10,
    val autoSnoozeMax: Int = 4,
) {
    init {
        require(graceMinutes >= 0) { "graceMinutes must be >= 0" }
        require(ringTimeoutSeconds > 0) { "ringTimeoutSeconds must be > 0" }
        require(defaultSnoozeMinutes > 0) { "defaultSnoozeMinutes must be > 0" }
        require(autoSnoozeBaseMinutes > 0) { "autoSnoozeBaseMinutes must be > 0" }
        require(autoSnoozeMax >= 0) { "autoSnoozeMax must be >= 0" }
    }
}
