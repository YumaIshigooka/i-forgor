package es.ishigooka.iforgor.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class ClockTickTest {
    @Test
    fun `waits to the next minute boundary`() {
        assertEquals(
            30_000L,
            millisUntilNextMinute(Instant.parse("2026-12-24T09:06:30Z")),
        )
    }

    @Test
    fun `an exact minute boundary waits a full minute`() {
        assertEquals(
            60_000L,
            millisUntilNextMinute(Instant.parse("2026-12-24T09:06:00Z")),
        )
    }
}
