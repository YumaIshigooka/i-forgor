package es.ishigooka.iforgor.ui.ring

import es.ishigooka.iforgor.domain.Dose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SnoozeUntilTest {
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-07T07:00:00Z") // 08:00 Madrid

    private fun dose(
        id: Long,
        at: Instant,
    ) = Dose(
        id = id,
        ruleId = id,
        pillId = 1L,
        localDate = at.atZone(zone).toLocalDate(),
        scheduledAt = at,
    )

    @Test
    fun `the target resolves the local date and time in the zone`() {
        assertEquals(
            Instant.parse("2026-12-07T08:00:00Z"),
            snoozeTarget(LocalDate.of(2026, 12, 7), LocalTime.of(9, 0), zone),
        )
    }

    @Test
    fun `the crossing dose is the first later dose before the target`() {
        val first = dose(2L, now.plusSeconds(3600))
        val second = dose(3L, now.plusSeconds(7200))

        assertEquals(
            first,
            crossingDose(listOf(second, first), now, now.plusSeconds(10_800)),
        )
    }

    @Test
    fun `a dose at or after the target does not cross`() {
        val atTarget = dose(2L, now.plusSeconds(3600))

        assertNull(crossingDose(listOf(atTarget), now, now.plusSeconds(3600)))
        assertNull(crossingDose(listOf(dose(3L, now.plusSeconds(7200))), now, now.plusSeconds(3600)))
    }

    @Test
    fun `a dose in the past does not cross`() {
        val past = dose(2L, now.plusSeconds(-600))

        assertNull(crossingDose(listOf(past), now, now.plusSeconds(3600)))
    }
}
