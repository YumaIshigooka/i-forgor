package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class PillDraftTest {
    @Test
    fun `a new draft defaults to a full-screen alarm`() {
        assertEquals(RingStyle.FULL_SCREEN, PillDraft.blank().ringStyle)
    }

    @Test
    fun `a blank draft needs a name and keeps one default reminder`() {
        val draft = PillDraft.blank()

        assertEquals(setOf(PillDraftError.NAME), draft.errors())
        assertEquals(1, draft.rules.size)
        assertEquals(LocalTime.of(8, 0), draft.rules.single().defaultTime)
    }

    @Test
    fun `a name above the storage limit is rejected`() {
        val longest = "x".repeat(Pill.MAX_NAME_LENGTH)
        val draft = PillDraft.blank().copy(name = longest)

        assertEquals(emptySet<PillDraftError>(), draft.errors())
        assertEquals(
            setOf(PillDraftError.NAME_TOO_LONG),
            draft.copy(name = "x".repeat(Pill.MAX_NAME_LENGTH + 1)).errors(),
        )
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
        val draft = PillDraft.blank().copy(name = "Aspirin", rules = emptyList())

        assertEquals(setOf(PillDraftError.NO_REMINDERS), draft.errors())
    }

    @Test
    fun `a course that ends before its start is rejected`() {
        val march = LocalDate.of(2026, 3, 1)
        val february = LocalDate.of(2026, 2, 1)
        val draft = PillDraft.blank().copy(name = "Aspirin")

        val inverted =
            draft.copy(
                rules = listOf(AlarmRule(startDate = march, endDate = february)),
            )
        val valid =
            draft.copy(
                rules = listOf(AlarmRule(startDate = february, endDate = march)),
            )

        assertEquals(setOf(PillDraftError.DATE_WINDOW), inverted.errors())
        assertEquals(emptySet<PillDraftError>(), valid.errors())
    }

    @Test
    fun `the edit is trimmed and blank optionals become null`() {
        val edit =
            PillDraft
                .blank()
                .copy(
                    name = "  Aspirin  ",
                    strength = "  ",
                    notes = " after food ",
                    units = "2",
                    active = false,
                ).toEdit()

        assertEquals("Aspirin", edit.name)
        assertNull(edit.strength)
        assertEquals("after food", edit.notes)
        assertEquals(2, edit.unitsPerDose)
        assertFalse(edit.active)
        assertEquals(1, edit.rules.size)
    }

    @Test
    fun `the edit carries the rules the user removed`() {
        val draft =
            PillDraft
                .blank()
                .copy(name = "Aspirin", rules = listOf(AlarmRule(id = 3L)))

        val edit = draft.toEdit(removedRuleIds = setOf(9L))

        assertEquals(setOf(9L), edit.removedRuleIds)
        assertEquals(listOf(3L), edit.rules.map { it.id })
    }

    @Test
    fun `rules are kept in time order`() {
        val late = AlarmRule(defaultTime = LocalTime.of(23, 30))
        val draft =
            PillDraft
                .blank()
                .copy(name = "Aspirin", rules = listOf(late, AlarmRule(defaultTime = LocalTime.of(8, 0))))

        val sorted = draft.withRules(draft.rules + AlarmRule(defaultTime = LocalTime.of(0, 30)))

        assertEquals(
            listOf(LocalTime.of(0, 30), LocalTime.of(8, 0), LocalTime.of(23, 30)),
            sorted.rules.map { it.defaultTime },
        )
    }

    @Test
    fun `new rules start at their first upcoming occurrence`() {
        val zone = ZoneId.of("Europe/Madrid")
        val now = Instant.parse("2026-12-10T12:00:00Z") // 13:00 local
        val passedToday = AlarmRule(defaultTime = LocalTime.of(8, 0))
        val laterToday = AlarmRule(defaultTime = LocalTime.of(20, 0))
        val existing = AlarmRule(id = 5L, defaultTime = LocalTime.of(9, 0))
        val explicit = AlarmRule(defaultTime = LocalTime.of(7, 0), startDate = LocalDate.of(2026, 12, 1))
        val draft =
            PillDraft.blank().copy(
                name = "Aspirin",
                rules = listOf(passedToday, laterToday, existing, explicit),
            )

        val rules = draft.toEdit(now = now, zone = zone).rules

        assertEquals(LocalDate.of(2026, 12, 11), rules.single { it.defaultTime == LocalTime.of(8, 0) }.startDate)
        assertEquals(LocalDate.of(2026, 12, 10), rules.single { it.defaultTime == LocalTime.of(20, 0) }.startDate)
        assertNull(rules.single { it.id == 5L }.startDate)
        assertEquals(LocalDate.of(2026, 12, 1), rules.single { it.defaultTime == LocalTime.of(7, 0) }.startDate)
    }

    @Test
    fun `rules stay minute precision and point at the pill`() {
        val rules =
            PillDraft
                .blank()
                .copy(name = "Aspirin", rules = listOf(AlarmRule(defaultTime = LocalTime.of(7, 30))))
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

        assertEquals(3L, draft.rules.single().id)
        assertEquals(false, draft.rules.single().enabled)
        assertEquals(rule.overrides, draft.rules.single().overrides)
        assertEquals(rule.startDate, draft.rules.single().startDate)
        assertEquals(rule.endDate, draft.rules.single().endDate)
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
    fun `an invalid draft fails fast instead of writing a half pill`() {
        assertThrows(IllegalStateException::class.java) { PillDraft.blank().toEdit() }
    }
}
