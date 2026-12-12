package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule

/**
 * What the user changed about one pill.
 *
 * An edit is an intent, not a detached copy of [es.ishigooka.iforgor.domain.Pill]:
 * the repository merges the stored pill (colour, stock, sound, ring style) and
 * the stored rules (overrides, date window, rows the snapshot skipped as
 * corrupt) inside the write transaction. Only fields listed here are written,
 * and only [removedRuleIds] delete a rule.
 */
data class PillEdit(
    val pillId: Long = 0L,
    val name: String,
    val strength: String? = null,
    val notes: String? = null,
    val unitsPerDose: Int = 1,
    val active: Boolean = true,
    val rules: List<AlarmRule> = emptyList(),
    val removedRuleIds: Set<Long> = emptySet(),
)
