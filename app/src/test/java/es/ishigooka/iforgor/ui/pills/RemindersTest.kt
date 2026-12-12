package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.CourseWindow
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class RemindersTest {
    private val eight = LocalTime.of(8, 0)
    private val nine = LocalTime.of(9, 0)

    @Test
    fun `a custom time equal to the default is not stored`() {
        val result = overrideAt(eight, emptyMap(), DayOfWeek.MONDAY, eight)

        assertEquals(emptyMap<DayOfWeek, LocalTime>(), result)
    }

    @Test
    fun `a different custom time is stored`() {
        val result = overrideAt(eight, emptyMap(), DayOfWeek.MONDAY, nine)

        assertEquals(mapOf(DayOfWeek.MONDAY to nine), result)
    }

    @Test
    fun `changing a custom time keeps the other days`() {
        val start = mapOf(DayOfWeek.MONDAY to nine)

        val result = overrideAt(eight, start, DayOfWeek.SATURDAY, LocalTime.of(10, 0))

        assertEquals(
            mapOf(DayOfWeek.MONDAY to nine, DayOfWeek.SATURDAY to LocalTime.of(10, 0)),
            result,
        )
    }

    @Test
    fun `setting a day back to the default removes its override`() {
        val start = mapOf(DayOfWeek.MONDAY to nine)

        val result = overrideAt(eight, start, DayOfWeek.MONDAY, eight)

        assertEquals(emptyMap<DayOfWeek, LocalTime>(), result)
    }

    @Test
    fun `the summary lists the default and every custom day in week order`() {
        val rule =
            AlarmRule(
                defaultTime = eight,
                overrides = mapOf(DayOfWeek.SUNDAY to nine, DayOfWeek.FRIDAY to nine),
                startDate = LocalDate.of(2026, 1, 1),
            )

        val summary = reminderSummary(rule)

        assertEquals(eight, summary.defaultTime)
        assertEquals(listOf(DayOfWeek.FRIDAY to nine, DayOfWeek.SUNDAY to nine), summary.overrides)
        assertEquals(CourseWindow(start = LocalDate.of(2026, 1, 1)), summary.window)
    }

    @Test
    fun `normalizing drops only entries equal to the default`() {
        val overrides = mapOf(DayOfWeek.MONDAY to eight, DayOfWeek.TUESDAY to nine)

        val result = normalizedOverrides(eight, overrides)

        assertEquals(mapOf(DayOfWeek.TUESDAY to nine), result)
    }
}
