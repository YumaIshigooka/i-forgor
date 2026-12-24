package es.ishigooka.iforgor.time

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AppTimeTest {
    @Test
    fun `a fixed time keeps its instant and zone`() {
        val zone = ZoneId.of("Europe/Madrid")
        val now = Instant.parse("2026-12-10T12:00:00Z")
        val time = AppTime.fixed(Clock.fixed(now, zone))

        assertEquals(now, time.now())
        assertEquals(zone, time.zone())
        assertEquals(LocalDate.of(2026, 12, 10), time.today())
    }

    @Test
    fun `providers are read on every call`() {
        var now = Instant.parse("2026-12-10T12:00:00Z")
        var zone = ZoneId.of("Europe/Madrid")
        val time = AppTime(nowProvider = { now }, zoneProvider = { zone })

        now = Instant.parse("2026-12-11T12:00:00Z")
        zone = ZoneId.of("America/New_York")

        assertEquals(now, time.now())
        assertEquals(zone, time.zone())
        assertEquals(LocalDate.of(2026, 12, 11), time.today())
    }
}
