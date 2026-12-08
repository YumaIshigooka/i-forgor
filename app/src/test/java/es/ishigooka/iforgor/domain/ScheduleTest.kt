package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The schedule engine is the only genuinely tricky logic in the app, so it is
 * tested as pure functions: no Android, no clock, no database.
 *
 * Europe/Madrid is a useful test zone: it observes DST, and the spring-forward
 * gap falls at 02:00-03:00 — right where a nightly medication might sit.
 */
class ScheduleTest {
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")

    private fun rule(
        time: String = "08:00",
        overrides: Map<DayOfWeek, String> = emptyMap(),
        enabled: Boolean = true,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
    ) = AlarmRule(
        defaultTime = LocalTime.parse(time),
        overrides = overrides.mapValues { LocalTime.parse(it.value) },
        enabled = enabled,
        startDate = startDate,
        endDate = endDate,
    )

    private fun at(iso: String): Instant = Instant.parse(iso)

    // 2026-12-07 is a Monday. Madrid is UTC+1 in winter, so 08:00 local = 07:00Z.

    @Test
    fun `next occurrence is later today when the time has not passed`() {
        assertEquals(
            at("2026-12-07T07:00:00Z"),
            Schedule.nextOccurrence(rule(), at("2026-12-07T06:30:00Z"), zone),
        )
    }

    @Test
    fun `occurrence exactly at the reference instant is skipped`() {
        assertEquals(
            at("2026-12-08T07:00:00Z"),
            Schedule.nextOccurrence(rule(), at("2026-12-07T07:00:00Z"), zone),
        )
    }

    @Test
    fun `per-day override applies to that weekday and default to the rest`() {
        val saturdayLater = rule(overrides = mapOf(DayOfWeek.SATURDAY to "10:00"))

        // Saturday 2026-12-12: 10:00 local = 09:00Z.
        assertEquals(
            at("2026-12-12T09:00:00Z"),
            Schedule.nextOccurrence(saturdayLater, at("2026-12-12T06:30:00Z"), zone),
        )
        // Friday 2026-12-11: still the 08:00 default = 07:00Z.
        assertEquals(
            at("2026-12-11T07:00:00Z"),
            Schedule.nextOccurrence(saturdayLater, at("2026-12-11T06:30:00Z"), zone),
        )
        // Sunday 2026-12-13: back to the default.
        assertEquals(
            at("2026-12-13T07:00:00Z"),
            Schedule.nextOccurrence(saturdayLater, at("2026-12-13T06:30:00Z"), zone),
        )
    }

    @Test
    fun `an override can target any weekday, not only the weekend`() {
        val wednesday = rule(overrides = mapOf(DayOfWeek.WEDNESDAY to "09:30"))
        // Wednesday 2026-12-09: 09:30 local = 08:30Z.
        assertEquals(
            at("2026-12-09T08:30:00Z"),
            Schedule.nextOccurrence(wednesday, at("2026-12-09T07:00:00Z"), zone),
        )
    }

    @Test
    fun `days without an override fall back to the default time`() {
        val r = rule(time = "08:00", overrides = mapOf(DayOfWeek.SATURDAY to "10:00"))
        assertEquals(LocalTime.parse("08:00"), Schedule.effectiveTime(r, DayOfWeek.MONDAY))
        assertEquals(LocalTime.parse("10:00"), Schedule.effectiveTime(r, DayOfWeek.SATURDAY))
    }

    @Test
    fun `a local time inside the spring-forward gap moves to the first valid instant`() {
        // 2026-03-29: 02:00 CET jumps to 03:00 CEST, so 02:30 does not exist.
        val nightly = rule(time = "02:30")
        val occurrence =
            requireNotNull(
                Schedule.occurrenceOn(nightly, LocalDate.of(2026, 3, 29), zone),
            )
        assertEquals(at("2026-03-29T01:30:00Z"), occurrence)
        // ...and it is 03:30 local, not 02:30.
        assertEquals(LocalTime.parse("03:30"), occurrence.atZone(zone).toLocalTime())
    }

    @Test
    fun `a local time inside the fall-back overlap fires once, on the earlier offset`() {
        // 2026-10-25: 03:00 CEST falls back to 02:00 CET, so 02:30 happens twice.
        val occurrence =
            requireNotNull(
                Schedule.occurrenceOn(rule(time = "02:30"), LocalDate.of(2026, 10, 25), zone),
            )
        assertEquals(at("2026-10-25T00:30:00Z"), occurrence)
    }

    @Test
    fun `a disabled rule is skipped by every occurrence function`() {
        val disabled = rule(enabled = false)
        val date = LocalDate.of(2026, 12, 7)
        assertNull(Schedule.occurrenceOn(disabled, date, zone))
        assertNull(Schedule.nextOccurrence(disabled, at("2026-12-07T00:00:00Z"), zone))
        assertNull(Schedule.previousOccurrence(disabled, at("2026-12-07T00:00:00Z"), zone))
    }

    @Test
    fun `nothing is scheduled after the end date`() {
        val course = rule(endDate = LocalDate.of(2026, 12, 7))
        // Today's 08:00 has already passed, and the course ends today.
        assertNull(Schedule.nextOccurrence(course, at("2026-12-07T07:00:00Z"), zone))
    }

    @Test
    fun `a future start date is respected without scanning day by day`() {
        val course = rule(startDate = LocalDate.of(2026, 12, 20))
        assertEquals(
            at("2026-12-20T07:00:00Z"),
            Schedule.nextOccurrence(course, at("2026-12-07T00:00:00Z"), zone),
        )
    }

    @Test
    fun `the previous occurrence is found for late alarms and boot catch-up`() {
        // It is 08:30 local; the last scheduled dose was today at 08:00.
        assertEquals(
            at("2026-12-07T07:00:00Z"),
            Schedule.previousOccurrence(rule(), at("2026-12-07T07:30:00Z"), zone),
        )
    }

    @Test
    fun `the week wraps from Sunday back to Monday`() {
        // Sunday 2026-12-13 09:00 local; next is Monday 08:00.
        assertEquals(
            at("2026-12-14T07:00:00Z"),
            Schedule.nextOccurrence(rule(), at("2026-12-13T08:00:00Z"), zone),
        )
    }

    @Test
    fun `a single-day course fires once`() {
        val course =
            rule(
                startDate = LocalDate.of(2026, 12, 7),
                endDate = LocalDate.of(2026, 12, 7),
            )
        assertEquals(
            at("2026-12-07T07:00:00Z"),
            Schedule.nextOccurrence(course, at("2026-12-07T06:30:00Z"), zone),
        )
        assertNull(Schedule.nextOccurrence(course, at("2026-12-07T07:00:00Z"), zone))
    }

    @Test
    fun `an inverted start and end date never fires`() {
        val broken =
            rule(
                startDate = LocalDate.of(2026, 12, 10),
                endDate = LocalDate.of(2026, 12, 9),
            )
        assertNull(Schedule.nextOccurrence(broken, at("2026-12-01T00:00:00Z"), zone))
    }

    @Test
    fun `all seven overrides replace the default`() {
        val overrides =
            mapOf(
                DayOfWeek.MONDAY to "09:00",
                DayOfWeek.TUESDAY to "09:10",
                DayOfWeek.WEDNESDAY to "09:20",
                DayOfWeek.THURSDAY to "09:30",
                DayOfWeek.FRIDAY to "09:40",
                DayOfWeek.SATURDAY to "09:50",
                DayOfWeek.SUNDAY to "10:00",
            )
        val r = rule(time = "08:00", overrides = overrides)

        overrides.forEach { (day, time) ->
            assertEquals(LocalTime.parse(time), Schedule.effectiveTime(r, day))
        }
        // Monday 09:00 CET = 08:00Z, proving the override path is used.
        assertEquals(
            at("2026-12-07T08:00:00Z"),
            Schedule.nextOccurrence(r, at("2026-12-07T07:30:00Z"), zone),
        )
    }

    @Test
    fun `a course starting today after its time waits until tomorrow`() {
        val course = rule(startDate = LocalDate.of(2026, 12, 7))
        assertEquals(
            at("2026-12-08T07:00:00Z"),
            Schedule.nextOccurrence(course, at("2026-12-07T07:30:00Z"), zone),
        )
    }

    @Test
    fun `previous occurrence is strictly before the reference instant`() {
        assertEquals(
            at("2026-12-06T07:00:00Z"),
            Schedule.previousOccurrence(rule(), at("2026-12-07T07:00:00Z"), zone),
        )
    }

    @Test
    fun `next occurrence after the first overlapping time skips to the next day`() {
        // 2026-10-25 02:30 happens at 00:30Z and again at 01:30Z; next must be next day.
        assertEquals(
            at("2026-10-26T01:30:00Z"),
            Schedule.nextOccurrence(rule(time = "02:30"), at("2026-10-25T00:30:00Z"), zone),
        )
    }

    @Test
    fun `previous occurrence before a gap-shifted time stays on the previous day`() {
        // 2026-03-29 02:30 is gap-shifted to 03:30 (01:30Z); at 03:00 it has not happened.
        assertEquals(
            at("2026-03-28T01:30:00Z"),
            Schedule.previousOccurrence(rule(time = "02:30"), at("2026-03-29T01:00:00Z"), zone),
        )
    }

    @Test
    fun `a late-evening rule does not roll into the wrong day`() {
        // Monday 2026-12-07 23:59 local = 22:59Z.
        assertEquals(
            at("2026-12-08T22:59:00Z"),
            Schedule.nextOccurrence(rule(time = "23:59"), at("2026-12-07T22:59:00Z"), zone),
        )
    }

    @Test
    fun `a rule crosses the year boundary`() {
        assertEquals(
            at("2027-01-01T22:59:00Z"),
            Schedule.nextOccurrence(rule(time = "23:59"), at("2026-12-31T22:59:00Z"), zone),
        )
    }

    @Test
    fun `a leap day is just another date`() {
        assertEquals(
            at("2028-02-29T07:00:00Z"),
            Schedule.nextOccurrence(rule(), at("2028-02-28T07:30:00Z"), zone),
        )
    }

    @Test
    fun `previous occurrence is null before the course starts`() {
        val course = rule(startDate = LocalDate.of(2026, 12, 10))
        assertNull(Schedule.previousOccurrence(course, at("2026-12-07T00:00:00Z"), zone))
    }

    @Test
    fun `previous occurrence only looks back eight days`() {
        val course = rule(endDate = LocalDate.of(2026, 12, 7))
        // Seven days after the end is still inside the window.
        assertEquals(
            at("2026-12-07T07:00:00Z"),
            Schedule.previousOccurrence(course, at("2026-12-14T00:00:00Z"), zone),
        )
        // Eight days after the end is outside it (documented recent-lookback limit).
        assertNull(Schedule.previousOccurrence(course, at("2026-12-15T00:00:00Z"), zone))
    }

    @Test
    fun `a midnight rule fires at the start of the day`() {
        val midnight = rule(time = "00:00")
        // 2026-12-07 00:00 Madrid = 2026-12-06T23:00Z.
        assertEquals(
            at("2026-12-06T23:00:00Z"),
            Schedule.nextOccurrence(midnight, at("2026-12-06T22:30:00Z"), zone),
        )
        assertEquals(
            at("2026-12-07T23:00:00Z"),
            Schedule.nextOccurrence(midnight, at("2026-12-06T23:00:00Z"), zone),
        )
    }

    @Test
    fun `a leap day works as a course window`() {
        val course =
            rule(
                startDate = LocalDate.of(2028, 2, 29),
                endDate = LocalDate.of(2028, 2, 29),
            )
        assertEquals(
            at("2028-02-29T07:00:00Z"),
            Schedule.nextOccurrence(course, at("2028-02-28T07:00:00Z"), zone),
        )
        assertNull(Schedule.nextOccurrence(course, at("2028-02-29T07:00:00Z"), zone))
    }
}
