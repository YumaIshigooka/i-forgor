package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class RingPresentationTest {
    private val date: LocalDate = LocalDate.of(2026, 12, 7)

    private fun dose(
        id: Long,
        pillId: Long,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = pillId,
        localDate = date,
        scheduledAt = Instant.parse("2026-12-07T07:00:00Z"),
    )

    @Test
    fun `notification is the default presentation`() {
        val presentation =
            ringPresentation(
                listOf(dose(1L, 1L)),
                mapOf(1L to Pill(id = 1L, name = "A")),
            )

        assertFalse(presentation.fullScreen)
        assertNull(presentation.soundPath)
    }

    @Test
    fun `one full-screen pill makes the merged ring full screen`() {
        val presentation =
            ringPresentation(
                listOf(dose(1L, 1L), dose(2L, 2L)),
                mapOf(
                    1L to Pill(id = 1L, name = "A", ringStyle = RingStyle.NOTIFICATION),
                    2L to Pill(id = 2L, name = "B", ringStyle = RingStyle.FULL_SCREEN),
                ),
            )

        assertTrue(presentation.fullScreen)
    }

    @Test
    fun `the custom sound is chosen by pill id, not dose order`() {
        val pills =
            mapOf(
                1L to Pill(id = 1L, name = "A", soundPath = "content://a"),
                2L to Pill(id = 2L, name = "B", soundPath = "content://b"),
            )

        val presentation = ringPresentation(listOf(dose(9L, 2L), dose(3L, 1L)), pills)

        assertEquals("content://a", presentation.soundPath)
    }

    @Test
    fun `a pill without a custom sound falls back to the system alarm`() {
        val presentation =
            ringPresentation(
                listOf(dose(1L, 1L)),
                mapOf(1L to Pill(id = 1L, name = "A", soundPath = null)),
            )

        assertNull(presentation.soundPath)
    }
}
