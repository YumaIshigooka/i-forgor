package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PillDraftTest {
    @Test
    fun `a blank draft needs a name and keeps one default reminder`() {
        val draft = PillDraft.blank()

        assertEquals(setOf(PillDraftError.NAME), draft.errors())
        assertEquals(1, draft.reminders.size)
        assertEquals(LocalTime.of(8, 0), draft.reminders.single().time)
    }

    @Test
    fun `units must be a whole number of at least one`() {
        val draft = PillDraft.blank().copy(name = "Aspirin")

        assertEquals(setOf(PillDraftError.UNITS), draft.copy(units = "").errors())
        assertEquals(setOf(PillDraftError.UNITS), draft.copy(units = "1.5").errors())
        assertEquals(setOf(PillDraftError.UNITS), draft.copy(units = "0").errors())
        assertEquals(emptySet<PillDraftError>(), draft.copy(units = "2").errors())
    }

    @Test
    fun `a pill needs at least one reminder`() {
        val draft = PillDraft.blank().copy(name = "Aspirin", reminders = emptyList())

        assertEquals(setOf(PillDraftError.NO_REMINDERS), draft.errors())
    }

    @Test
    fun `the pill is trimmed and blank optionals become null`() {
        val pill =
            PillDraft
                .blank()
                .copy(
                    name = "  Aspirin  ",
                    strength = "  ",
                    notes = " after food ",
                    units = "2",
                    active = false,
                ).toPill()

        assertEquals("Aspirin", pill.name)
        assertNull(pill.strength)
        assertEquals("after food", pill.notes)
        assertEquals(2, pill.unitsPerDose)
        assertFalse(pill.active)
    }

    @Test
    fun `rules stay minute precision and point at the pill`() {
        val rules =
            PillDraft
                .blank()
                .copy(name = "Aspirin", reminders = listOf(ReminderDraft(time = LocalTime.of(7, 30))))
                .toRules(pillId = 7L)

        assertEquals(7L, rules.single().pillId)
        assertEquals(LocalTime.of(7, 30), rules.single().defaultTime)
        assertEquals(0, rules.single().defaultTime.second)
    }

    @Test
    fun `loading an existing pill preserves ids overrides and the date window`() {
        val rule =
            AlarmRule(
                id = 3L,
                pillId = 9L,
                defaultTime = LocalTime.of(7, 30),
                overrides = mapOf(DayOfWeek.SATURDAY to LocalTime.of(9, 0)),
                enabled = false,
                startDate = LocalDate.of(2026, 1, 1),
                endDate = LocalDate.of(2026, 3, 1),
            )
        val pill = Pill(id = 9L, name = "Aspirin", strength = "100 mg", unitsPerDose = 3, active = false)

        val draft = PillDraft.from(pill, listOf(rule))

        assertEquals(3L, draft.reminders.single().id)
        assertEquals(false, draft.reminders.single().enabled)
        assertEquals(rule.overrides, draft.reminders.single().overrides)
        assertEquals(rule.startDate, draft.reminders.single().startDate)
        assertEquals(rule.endDate, draft.reminders.single().endDate)
        assertEquals("100 mg", draft.strength)
        assertEquals(3, draft.units.toInt())
    }

    @Test
    fun `saving an unedited draft keeps the rule exactly`() {
        val rule =
            AlarmRule(
                id = 3L,
                pillId = 9L,
                defaultTime = LocalTime.of(7, 30),
                overrides = mapOf(DayOfWeek.SUNDAY to LocalTime.of(11, 15)),
                startDate = LocalDate.of(2026, 2, 1),
            )
        val pill = Pill(id = 9L, name = "Aspirin")

        val again = PillDraft.from(pill, listOf(rule)).toRules(pillId = 9L).single()

        assertEquals(rule, again)
    }

    @Test
    fun `the reminder encoding round-trips ids overrides and dates`() {
        val reminders =
            listOf(
                ReminderDraft(
                    id = 4L,
                    time = LocalTime.of(6, 5),
                    enabled = false,
                    overrides = mapOf(DayOfWeek.MONDAY to LocalTime.of(7, 0), DayOfWeek.FRIDAY to LocalTime.of(8, 45)),
                    startDate = LocalDate.of(2026, 1, 2),
                    endDate = LocalDate.of(2026, 12, 31),
                ),
                ReminderDraft(time = LocalTime.of(20, 0)),
            )

        assertEquals(reminders, decodeReminders(encodeReminders(reminders)))
        assertEquals(emptyList<ReminderDraft>(), decodeReminders(""))
    }

    @Test
    fun `an invalid draft fails fast instead of writing a half pill`() {
        assertThrows(IllegalStateException::class.java) { PillDraft.blank().toPill() }
        assertThrows(IllegalStateException::class.java) { PillDraft.blank().toRules(pillId = 1L) }
    }

    @Test
    fun `the next reminder is the earliest upcoming rule`() {
        val zone = ZoneId.of("Europe/Madrid")
        val now = Instant.parse("2026-12-10T06:30:00Z") // 07:30 Madrid
        val rules =
            listOf(
                AlarmRule(defaultTime = LocalTime.of(20, 0)),
                AlarmRule(defaultTime = LocalTime.of(8, 0)),
            )

        assertEquals(
            Instant.parse("2026-12-10T07:00:00Z"),
            nextReminder(rules, now, zone),
        )
    }

    @Test
    fun `a pill with no enabled rule is paused`() {
        val pill = Pill(name = "Aspirin")

        assertTrue(isPaused(pill, emptyList()))
        assertTrue(isPaused(pill, listOf(AlarmRule(enabled = false))))
        assertTrue(isPaused(pill.copy(active = false), listOf(AlarmRule())))
        assertFalse(isPaused(pill, listOf(AlarmRule())))
    }
}
