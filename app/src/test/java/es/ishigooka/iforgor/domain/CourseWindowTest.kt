package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CourseWindowTest {
    private val january1 = LocalDate.of(2026, 1, 1)
    private val january31 = LocalDate.of(2026, 1, 31)

    @Test
    fun `bounds are inclusive`() {
        val window = CourseWindow(start = january1, end = january31)

        assertTrue(window.contains(january1))
        assertTrue(window.contains(january31))
        assertTrue(window.contains(LocalDate.of(2026, 1, 15)))
        assertFalse(window.contains(LocalDate.of(2025, 12, 31)))
        assertFalse(window.contains(LocalDate.of(2026, 2, 1)))
    }

    @Test
    fun `open bounds cover their side`() {
        assertTrue(CourseWindow().contains(LocalDate.of(1999, 1, 1)))
        assertTrue(CourseWindow(start = january1).contains(january1))
        assertFalse(CourseWindow(start = january1).contains(LocalDate.of(2025, 12, 31)))
        assertTrue(CourseWindow(end = january31).contains(january31))
        assertFalse(CourseWindow(end = january31).contains(LocalDate.of(2026, 2, 1)))
    }

    @Test
    fun `an inverted window is invalid and excludes every date`() {
        val inverted = CourseWindow(start = january31, end = january1)

        assertFalse(inverted.isValid)
        assertFalse(inverted.contains(january1))
        assertFalse(inverted.contains(january31))
        assertFalse(inverted.contains(LocalDate.of(2026, 1, 15)))
        assertTrue(CourseWindow(start = january1, end = january31).isValid)
    }

    @Test
    fun `a rule exposes its window`() {
        val rule = AlarmRule(startDate = january1, endDate = january31)

        assertEquals(CourseWindow(start = january1, end = january31), rule.courseWindow)
    }
}
