package es.ishigooka.iforgor.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure schedule math: no Android, no clock, no I/O. Every function is a
 * function of its arguments, which is what makes weekday and DST behaviour
 * testable.
 *
 * Times are stored as local time-of-day and resolved against the device zone
 * on the day in question, never as absolute instants. A DST change or a trip
 * therefore moves the alarm the way a human expects ("08:00 wherever I am").
 */
object Schedule {
    /** Enough days to cover a full week plus the current day. */
    private const val SEARCH_DAYS = 8

    fun effectiveTime(
        rule: AlarmRule,
        day: DayOfWeek,
    ): LocalTime = rule.overrides[day] ?: rule.defaultTime

    /**
     * The instant this rule fires on [date], or null if the rule is disabled
     * or outside its start/end window.
     *
     * A local time that does not exist (DST spring-forward gap) resolves to the
     * first valid instant after the gap: 02:30 becomes 03:30 on the day the
     * clocks jump. An ambiguous time (fall-back overlap) resolves to the
     * earlier offset, so the alarm fires once, not twice.
     */
    fun occurrenceOn(
        rule: AlarmRule,
        date: LocalDate,
        zone: ZoneId,
    ): Instant? {
        if (!rule.enabled) return null
        if (rule.startDate != null && date.isBefore(rule.startDate)) return null
        if (rule.endDate != null && date.isAfter(rule.endDate)) return null
        return ZonedDateTime.of(date, effectiveTime(rule, date.dayOfWeek), zone).toInstant()
    }

    /** First occurrence strictly after [after], or null if the rule has ended. */
    fun nextOccurrence(
        rule: AlarmRule,
        after: Instant,
        zone: ZoneId,
    ): Instant? {
        if (!rule.enabled) return null
        var date = after.atZone(zone).toLocalDate()
        if (rule.startDate != null && date.isBefore(rule.startDate)) date = rule.startDate
        repeat(SEARCH_DAYS) {
            val occurrence = occurrenceOn(rule, date, zone)
            if (occurrence != null && occurrence.isAfter(after)) return occurrence
            if (rule.endDate != null && !date.isBefore(rule.endDate)) return null
            date = date.plusDays(1)
        }
        return null
    }

    /**
     * Most recent occurrence strictly before [before], or null.
     *
     * Searches at most eight days back. This is a recent-occurrence
     * helper for boot catch-up, not a history API: an occurrence older than
     * the window returns null even if it exists (for example, a course that
     * ended more than a week ago).
     */
    fun previousOccurrence(
        rule: AlarmRule,
        before: Instant,
        zone: ZoneId,
    ): Instant? {
        if (!rule.enabled) return null
        var date = before.atZone(zone).toLocalDate()
        repeat(SEARCH_DAYS) {
            val occurrence = occurrenceOn(rule, date, zone)
            if (occurrence != null && occurrence.isBefore(before)) return occurrence
            date = date.minusDays(1)
        }
        return null
    }
}
