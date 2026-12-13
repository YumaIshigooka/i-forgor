package es.ishigooka.iforgor.domain

import java.time.LocalDate

/**
 * The optional inclusive first/last day of a course.
 *
 * One value for the rule, [Schedule], the editor and its validation, so the
 * bounds cannot disagree about inclusivity or about "end before start".
 */
data class CourseWindow(
    val start: LocalDate? = null,
    val end: LocalDate? = null,
) {
    val isValid: Boolean
        get() = start == null || end == null || !end.isBefore(start)

    fun contains(date: LocalDate): Boolean =
        (start == null || !date.isBefore(start)) &&
            (end == null || !date.isAfter(end))
}

/** The window a rule already stores, in the shared shape. */
val AlarmRule.courseWindow: CourseWindow
    get() = CourseWindow(start = startDate, end = endDate)
