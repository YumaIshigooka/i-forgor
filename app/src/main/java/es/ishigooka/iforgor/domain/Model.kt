package es.ishigooka.iforgor.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** How an alarm presents itself when it fires. */
enum class RingStyle {
    FULL_SCREEN,
    NOTIFICATION,
    ;

    companion object {
        val DEFAULT = FULL_SCREEN
    }
}

enum class DoseStatus { PENDING, TAKEN, SKIPPED, MISSED }

/**
 * A medication the user takes. [soundPath] null means the system alarm sound;
 * [ringStyle] is always explicit (the full-screen presentation is the default).
 */
data class Pill(
    val id: Long = 0L,
    val name: String,
    val strength: String? = null,
    val notes: String? = null,
    val colorArgb: Int = DEFAULT_COLOR,
    val stockCount: Int? = null,
    val unitsPerDose: Int = 1,
    val soundPath: String? = null,
    val ringStyle: RingStyle = RingStyle.DEFAULT,
    val active: Boolean = true,
) {
    init {
        require(name.isNotBlank()) { "pill name must not be blank" }
        require(unitsPerDose > 0) { "unitsPerDose must be > 0" }
        require(stockCount == null || stockCount >= 0) { "stockCount must be >= 0" }
    }

    companion object {
        const val MAX_NAME_LENGTH: Int = 512
        const val DEFAULT_COLOR: Int = 0xFF6750A4.toInt()
    }
}

/**
 * One daily alarm for a pill: a default time, plus an optional per-weekday
 * override. Days without an override fall back to [defaultTime] — that is the
 * whole "different schedule for certain days" feature, with no weekend
 * special-case.
 */
data class AlarmRule(
    val id: Long = 0L,
    val pillId: Long = 0L,
    val defaultTime: LocalTime = LocalTime.of(8, 0),
    val overrides: Map<DayOfWeek, LocalTime> = emptyMap(),
    val enabled: Boolean = true,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
) {
    init {
        require(defaultTime.second == 0 && defaultTime.nano == 0) {
            "defaultTime must be minute precision"
        }
        require(overrides.values.all { it.second == 0 && it.nano == 0 }) {
            "override times must be minute precision"
        }
    }
}

/**
 * A single expected dose occurrence and what the user did about it.
 *
 * [snoozedUntil] is set only while the dose is PENDING. [autoSnoozeCount] is
 * policy-enforced (default cap 4, configurable up to 10); persistence stores
 * whatever the policy writes.
 */
data class Dose(
    val id: Long = 0L,
    val ruleId: Long,
    val pillId: Long,
    /**
     * The pill's name captured when the pill was deleted, so terminal history
     * can still be labelled. Null while the pill exists (or for older rows).
     */
    val archivedPillName: String? = null,
    val localDate: LocalDate,
    val scheduledAt: Instant,
    val status: DoseStatus = DoseStatus.PENDING,
    val actedAt: Instant? = null,
    val snoozedUntil: Instant? = null,
    val autoSnoozeCount: Int = 0,
    val snoozeCount: Int = 0,
) {
    /** When this dose is due: its snooze target if it has one, else its schedule. */
    val dueAt: Instant
        get() = snoozedUntil ?: scheduledAt

    init {
        require(archivedPillName == null || archivedPillName.isNotBlank()) {
            "archived pill name must not be blank"
        }
        require(archivedPillName == null || archivedPillName.length <= Pill.MAX_NAME_LENGTH) {
            "archived pill name must be at most ${Pill.MAX_NAME_LENGTH} characters"
        }
        require(archivedPillName == null || status != DoseStatus.PENDING) {
            "a PENDING dose cannot carry an archived pill name"
        }
        require(autoSnoozeCount >= 0) { "autoSnoozeCount must be >= 0" }
        require(snoozeCount >= 0) { "snoozeCount must be >= 0" }
        require(actedAt == null || status != DoseStatus.PENDING) {
            "a PENDING dose cannot have actedAt"
        }
        require(snoozedUntil == null || status == DoseStatus.PENDING) {
            "only a PENDING dose can be snoozed"
        }
    }
}
