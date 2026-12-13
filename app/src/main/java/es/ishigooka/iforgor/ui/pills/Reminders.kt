package es.ishigooka.iforgor.ui.pills

import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Sets a day's custom time.
 *
 * A time equal to the default is not stored: it would pin the day and make it
 * ignore a later change to the default time. Pure so the dialog and the tests
 * share one rule.
 */
fun overrideAt(
    defaultTime: LocalTime,
    overrides: Map<DayOfWeek, LocalTime>,
    day: DayOfWeek,
    time: LocalTime,
): Map<DayOfWeek, LocalTime> = if (time == defaultTime) overrides - day else overrides + (day to time)

/** Drops entries that only restate the default time. */
fun normalizedOverrides(
    defaultTime: LocalTime,
    overrides: Map<DayOfWeek, LocalTime>,
): Map<DayOfWeek, LocalTime> = overrides.filterValues { it != defaultTime }
