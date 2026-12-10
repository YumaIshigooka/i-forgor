package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.data.PillEdit
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** Why the editor refuses to save; the screen maps each one to a message. */
enum class PillDraftError { NAME, UNITS, NO_REMINDERS }

/**
 * One reminder row of the editor.
 *
 * [overrides], [startDate] and [endDate] exist in [AlarmRule] but are not
 * editable yet (step 1b). They are carried through the draft unchanged so
 * opening and saving the editor can never drop a schedule feature that the
 * repository API can already express.
 */
data class ReminderDraft(
    val id: Long = 0L,
    val time: LocalTime = LocalTime.of(8, 0),
    val enabled: Boolean = true,
    val overrides: Map<DayOfWeek, LocalTime> = emptyMap(),
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
)

/**
 * The editable state of one pill.
 *
 * Numeric input is kept as a string while it is being typed, so the field can
 * be empty or half-typed without losing the edit. [errors] is the single
 * validation source the screen and [toPill]/[toRules] share.
 */
data class PillDraft(
    val id: Long = 0L,
    val name: String = "",
    val strength: String = "",
    val notes: String = "",
    val units: String = "1",
    val active: Boolean = true,
    val reminders: List<ReminderDraft> = listOf(ReminderDraft()),
) {
    fun errors(): Set<PillDraftError> =
        buildSet {
            if (name.isBlank()) add(PillDraftError.NAME)
            if (units.toIntOrNull()?.let { it >= 1 } != true) add(PillDraftError.UNITS)
            if (reminders.isEmpty()) add(PillDraftError.NO_REMINDERS)
        }

    /**
     * Maps the draft to an edit intent; requires [errors] to be empty.
     *
     * Only the editable fields are carried: the repository keeps the stored
     * colour, stock, sound, ring style and untouched rules. [removedRuleIds]
     * are the rules the user removed from the form.
     */
    fun toEdit(removedRuleIds: Set<Long> = emptySet()): PillEdit {
        check(errors().isEmpty()) { "draft is not valid: ${errors()}" }
        return PillEdit(
            pillId = id,
            name = name.trim(),
            strength = strength.trim().ifEmpty { null },
            notes = notes.trim().ifEmpty { null },
            unitsPerDose = units.toInt(),
            active = active,
            rules = toRules(pillId = id),
            removedRuleIds = removedRuleIds,
        )
    }

    /** Maps the reminders to rules of [pillId], sorted by time, preserving ids. */
    fun toRules(pillId: Long): List<AlarmRule> {
        check(errors().isEmpty()) { "draft is not valid: ${errors()}" }
        return reminders.sortedBy { it.time }.map { reminder ->
            AlarmRule(
                id = reminder.id,
                pillId = pillId,
                defaultTime = reminder.time,
                overrides = reminder.overrides,
                enabled = reminder.enabled,
                startDate = reminder.startDate,
                endDate = reminder.endDate,
            )
        }
    }

    /** Replaces the reminder list and keeps it in time order. */
    fun withReminders(reminders: List<ReminderDraft>): PillDraft = copy(reminders = reminders.sortedBy { it.time })

    companion object {
        fun blank(): PillDraft = PillDraft()

        fun from(
            pill: Pill?,
            rules: List<AlarmRule>,
        ): PillDraft {
            if (pill == null) return blank()
            return PillDraft(
                id = pill.id,
                name = pill.name,
                strength = pill.strength.orEmpty(),
                notes = pill.notes.orEmpty(),
                units = pill.unitsPerDose.toString(),
                active = pill.active,
                reminders =
                    rules.sortedBy { it.defaultTime }.map { rule ->
                        ReminderDraft(
                            id = rule.id,
                            time = rule.defaultTime,
                            enabled = rule.enabled,
                            overrides = rule.overrides,
                            startDate = rule.startDate,
                            endDate = rule.endDate,
                        )
                    },
            )
        }
    }
}
