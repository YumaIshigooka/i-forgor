package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule

/**
 * What the user changed about one pill.
 *
 * An edit is an intent, not a detached copy of [es.ishigooka.iforgor.domain.Pill]:
 * the repository merges the stored pill fields the edit does not name (colour,
 * stock, sound, ring style) inside the write transaction, and keeps every stored
 * rule the edit neither lists nor removes — including rows the snapshot skipped
 * as corrupt. A rule that *is* listed is written as given, so its overrides and
 * date window must be included; only [removedRuleIds] delete a rule.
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
