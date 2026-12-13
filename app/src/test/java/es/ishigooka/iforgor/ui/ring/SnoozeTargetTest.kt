package es.ishigooka.iforgor.ui.ring

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SnoozeTargetTest {
    @Test
    fun `the target resolves the local date and time in the zone`() {
        assertEquals(
            Instant.parse("2026-12-07T08:00:00Z"),
            snoozeTarget(
                LocalDate.of(2026, 12, 7),
                LocalTime.of(9, 0),
                ZoneId.of("Europe/Madrid"),
            ),
        )
    }
}
