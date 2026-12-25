package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PillOverviewTest {
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-10T06:45:00Z") // 07:45 Madrid, Thursday

    private fun pill(
        id: Long = 1L,
        name: String = "Aspirin",
        active: Boolean = true,
    ) = Pill(id = id, name = name, active = active)

    private fun rule(
        id: Long = 1L,
        pillId: Long = 1L,
        time: LocalTime = LocalTime.of(8, 0),
        enabled: Boolean = true,
        overrides: Map<DayOfWeek, LocalTime> = emptyMap(),
    ) = AlarmRule(
        id = id,
        pillId = pillId,
        defaultTime = time,
        enabled = enabled,
        overrides = overrides,
    )

    private fun dose(
        ruleId: Long,
        pillId: Long,
        scheduledAt: Instant,
        snoozedUntil: Instant? = null,
        status: DoseStatus = DoseStatus.PENDING,
    ) = Dose(
        ruleId = ruleId,
        pillId = pillId,
        localDate = scheduledAt.atZone(zone).toLocalDate(),
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
    )

    @Test
    fun `a snoozed pending dose is the next ring`() {
        val rule = rule(time = LocalTime.of(20, 0))
        val snoozed =
            dose(
                ruleId = rule.id,
                pillId = 1L,
                scheduledAt = Instant.parse("2026-12-10T06:40:00Z"),
                snoozedUntil = Instant.parse("2026-12-10T06:55:00Z"),
            )

        val overview =
            pillsOverview(
                Snapshot(pills = listOf(pill()), rules = listOf(rule), doses = listOf(snoozed)),
                now,
                zone,
            )

        assertEquals(
            PillStatus.Next(Instant.parse("2026-12-10T06:55:00Z")),
            overview.pills.single().status,
        )
    }

    @Test
    fun `a due pending dose outranks the schedule`() {
        val rule = rule(time = LocalTime.of(20, 0))
        val due =
            dose(
                ruleId = rule.id,
                pillId = 1L,
                scheduledAt = Instant.parse("2026-12-10T06:40:00Z"),
            )

        val overview =
            pillsOverview(
                Snapshot(pills = listOf(pill()), rules = listOf(rule), doses = listOf(due)),
                now,
                zone,
            )

        assertEquals(PillStatus.DueNow, overview.pills.single().status)
    }

    @Test
    fun `a resolved future occurrence is not the next ring`() {
        val rule = rule()
        val takenToday =
            dose(
                ruleId = rule.id,
                pillId = 1L,
                scheduledAt = Instant.parse("2026-12-10T07:00:00Z"),
                status = DoseStatus.TAKEN,
            )

        val overview =
            pillsOverview(
                Snapshot(pills = listOf(pill()), rules = listOf(rule), doses = listOf(takenToday)),
                now,
                zone,
            )

        assertEquals(
            PillStatus.Next(Instant.parse("2026-12-11T07:00:00Z")),
            overview.pills.single().status,
        )
    }

    @Test
    fun `a weekday override moves the next ring`() {
        val thursday = LocalDate.of(2026, 12, 10).dayOfWeek
        val rule = rule(overrides = mapOf(thursday to LocalTime.of(9, 0)))

        val overview =
            pillsOverview(
                Snapshot(pills = listOf(pill()), rules = listOf(rule)),
                now,
                zone,
            )

        // 09:00 Madrid in December is 08:00Z.
        assertEquals(
            PillStatus.Next(Instant.parse("2026-12-10T08:00:00Z")),
            overview.pills.single().status,
        )
    }

    @Test
    fun `an inactive pill or an all-disabled schedule is paused`() {
        val pausedPill =
            pillsOverview(
                Snapshot(pills = listOf(pill(active = false)), rules = listOf(rule())),
                now,
                zone,
            )
        val disabled = pillsOverview(Snapshot(pills = listOf(pill()), rules = listOf(rule(enabled = false))), now, zone)

        assertEquals(PillStatus.Paused, pausedPill.pills.single().status)
        assertEquals(PillStatus.Paused, disabled.pills.single().status)
    }

    @Test
    fun `a pill without rules has no next ring`() {
        val overview = pillsOverview(Snapshot(pills = listOf(pill())), now, zone)

        assertEquals(PillStatus.None, overview.pills.single().status)
    }

    @Test
    fun `pills are sorted by name and corrupt rows are passed through`() {
        val overview =
            pillsOverview(
                Snapshot(
                    pills = listOf(pill(id = 2L, name = "Zzz"), pill(id = 1L, name = "aaa")),
                    rules = listOf(rule(pillId = 2L), rule(id = 2L, pillId = 1L)),
                    corruptRows = 2,
                ),
                now,
                zone,
            )

        assertEquals(listOf("aaa", "Zzz"), overview.pills.map { it.pill.name })
        assertEquals(2, overview.corruptRows)
    }
}
