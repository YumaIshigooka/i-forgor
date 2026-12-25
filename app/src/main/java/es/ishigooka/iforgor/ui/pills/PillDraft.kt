package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.PillEdit
import es.ishigooka.iforgor.domain.PillPreferences
import es.ishigooka.iforgor.domain.RingStyle
import es.ishigooka.iforgor.domain.courseWindow

/** Why the editor refuses to save; the screen maps each one to a message. */
enum class PillDraftError { NAME, NAME_TOO_LONG, UNITS, NO_REMINDERS, DATE_WINDOW }

/**
 * The editable state of one pill.
 *
 * Rules are the domain model itself, not a mirror: the editor edits
 * [AlarmRule]s and the draft only adds the string-typed fields that are
 * mid-typing. [errors] is the single validation source the screen and
 * [toEdit] share.
 */
data class PillDraft(
    val id: Long = 0L,
    val name: String = "",
    val strength: String = "",
    val notes: String = "",
    val units: String = "1",
    val active: Boolean = true,
    val ringStyle: RingStyle = RingStyle.DEFAULT,
    val soundPath: String? = null,
    val rules: List<AlarmRule> = listOf(AlarmRule()),
) {
    fun errors(): Set<PillDraftError> =
        buildSet {
            if (name.isBlank()) add(PillDraftError.NAME)
            if (name.trim().length > Pill.MAX_NAME_LENGTH) add(PillDraftError.NAME_TOO_LONG)
            if (units.toIntOrNull()?.let { it >= 1 } != true) add(PillDraftError.UNITS)
            if (rules.isEmpty()) add(PillDraftError.NO_REMINDERS)
            if (rules.any { !it.courseWindow.isValid }) add(PillDraftError.DATE_WINDOW)
        }

    /**
     * Maps the draft to an edit intent; requires [errors] to be empty.
     *
     * Only the editable fields are carried: the repository merges the stored
     * pill and keeps rules that are not listed. [removedRuleIds] are the rules
     * the user removed from the form.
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
            preferences = PillPreferences(ringStyle = ringStyle, soundPath = soundPath),
        )
    }

    /** The rules, sorted by time and pointing at [pillId]. */
    fun toRules(pillId: Long): List<AlarmRule> = rules.sortedBy { it.defaultTime }.map { it.copy(pillId = pillId) }

    /** Replaces the rules and keeps them in time order. */
    fun withRules(rules: List<AlarmRule>): PillDraft = copy(rules = rules.sortedBy { it.defaultTime })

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
                ringStyle = pill.ringStyle,
                soundPath = pill.soundPath,
                rules = rules.sortedBy { it.defaultTime }.map { it.copy(pillId = pill.id) },
            )
        }
    }
}
