package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.history.TodayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PillAgendaTest {
    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-10T06:45:00Z") // 07:45 Madrid, Thursday
    private val today: LocalDate = now.atZone(zone).toLocalDate()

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
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
    ) = AlarmRule(
        id = id,
        pillId = pillId,
        defaultTime = time,
        enabled = enabled,
        startDate = startDate,
        endDate = endDate,
    )

    @Test
    fun `a pill with two reminders appears twice in chronological order`() {
        val snapshot =
            Snapshot(
                pills = listOf(pill()),
                rules =
                    listOf(
                        rule(id = 1, time = LocalTime.of(20, 0)),
                        rule(id = 2, time = LocalTime.of(8, 0)),
                    ),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertEquals(2, agenda.today.size)
        assertEquals(
            LocalTime.of(8, 0),
            agenda.today[0]
                .dueAt
                .atZone(zone)
                .toLocalTime(),
        )
        assertEquals(
            LocalTime.of(20, 0),
            agenda.today[1]
                .dueAt
                .atZone(zone)
                .toLocalTime(),
        )
        assertTrue(agenda.today.all { it.pillId == 1L })
        assertTrue(agenda.notDue.isEmpty())
    }

    @Test
    fun `a taken occurrence remains in today's agenda and is not repeated below`() {
        val done =
            Dose(
                id = 9,
                ruleId = 1,
                pillId = 1,
                localDate = today,
                scheduledAt = Instant.parse("2026-12-10T07:00:00Z"), // 08:00 Madrid
                status = DoseStatus.TAKEN,
            )
        val snapshot =
            Snapshot(
                pills = listOf(pill()),
                rules = listOf(rule()),
                doses = listOf(done),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertEquals(1, agenda.today.size)
        assertEquals(TodayState.TAKEN, agenda.today.single().state)
        assertTrue(agenda.notDue.isEmpty())
    }

    @Test
    fun `a pill with no occurrence today is in the not-due section`() {
        val snapshot =
            Snapshot(
                pills = listOf(pill()),
                rules = listOf(rule(startDate = today.plusDays(1))),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertTrue(agenda.today.isEmpty())
        assertEquals(listOf(1L), agenda.notDue.map { it.pill.id })
    }

    @Test
    fun `a pill with one due reminder and one future reminder is not listed as not due`() {
        val snapshot =
            Snapshot(
                pills = listOf(pill()),
                rules =
                    listOf(
                        rule(id = 1, time = LocalTime.of(20, 0)),
                        rule(id = 2, time = LocalTime.of(9, 0), startDate = today.plusDays(1)),
                    ),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertEquals(
            listOf(20L),
            agenda.today.map {
                it.dueAt
                    .atZone(zone)
                    .hour
                    .toLong()
            },
        )
        assertTrue(agenda.notDue.isEmpty())
    }

    @Test
    fun `a terminal dose for a deleted pill is not on Today`() {
        val orphan =
            Dose(
                id = 99,
                ruleId = 99,
                pillId = 99,
                archivedPillName = "Deleted",
                localDate = today,
                scheduledAt = Instant.parse("2026-12-10T07:00:00Z"),
                status = DoseStatus.TAKEN,
            )
        val snapshot =
            Snapshot(
                pills = listOf(pill()),
                doses = listOf(orphan),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertTrue(agenda.today.isEmpty())
        assertEquals(listOf(1L), agenda.notDue.map { it.pill.id })
    }

    @Test
    fun `a paused pill is listed as not due`() {
        val snapshot =
            Snapshot(
                pills = listOf(pill(active = false)),
                rules = listOf(rule()),
            )

        val agenda = pillAgenda(snapshot, now, zone)

        assertTrue(agenda.today.isEmpty())
        assertEquals(listOf(1L), agenda.notDue.map { it.pill.id })
    }
}
