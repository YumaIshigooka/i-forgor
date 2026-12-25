package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle

/**
 * What the user changed about one pill.
 *
 * An edit is an intent, not a detached copy of [Pill]: the repository merges
 * the stored fields the edit does not name (colour, stock) inside the write
 * transaction, and keeps every stored rule the edit neither lists nor removes —
 * including rows the snapshot skipped as corrupt. A rule that *is* listed is
 * written as given, so its overrides and date window must be included; only
 * [removedRuleIds] delete a rule. [preferences] is always the desired
 * presentation, so the edit is explicit about style and sound.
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
    val preferences: PillPreferences = PillPreferences(),
)

/** The presentation an edit wants: style is explicit, a null sound clears it. */
data class PillPreferences(
    val ringStyle: RingStyle = RingStyle.DEFAULT,
    val soundPath: String? = null,
)
