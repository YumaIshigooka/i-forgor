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
        require(graceMinutes in GRACE_MINUTES) {
            "graceMinutes must be in $GRACE_MINUTES"
        }
        require(ringTimeoutSeconds in RING_TIMEOUT_SECONDS) {
            "ringTimeoutSeconds must be in $RING_TIMEOUT_SECONDS"
        }
        require(ringTimeoutSeconds % 60 == 0) {
            "ringTimeoutSeconds must be whole minutes"
        }
        require(defaultSnoozeMinutes in DEFAULT_SNOOZE_MINUTES) {
            "defaultSnoozeMinutes must be in $DEFAULT_SNOOZE_MINUTES"
        }
        require(autoSnoozeBaseMinutes in AUTO_SNOOZE_BASE_MINUTES) {
            "autoSnoozeBaseMinutes must be in $AUTO_SNOOZE_BASE_MINUTES"
        }
        require(autoSnoozeMax in AUTO_SNOOZE_MAX) {
            "autoSnoozeMax must be in $AUTO_SNOOZE_MAX"
        }
    }

    companion object {
        val GRACE_MINUTES: IntRange = 0..240
        val RING_TIMEOUT_SECONDS: IntRange = 600..1800

        /** The same bound in the unit the settings screen edits. */
        val RING_TIMEOUT_MINUTES: IntRange = 10..30
        val DEFAULT_SNOOZE_MINUTES: IntRange = 1..60
        val AUTO_SNOOZE_BASE_MINUTES: IntRange = 1..60
        val AUTO_SNOOZE_MAX: IntRange = 0..10
    }
}
