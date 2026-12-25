package es.ishigooka.iforgor.read

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill

/** The display read state of the published snapshot. */
enum class SnapshotReadState {
    Loading,
    Loaded,
    Failed,
}

/**
 * The published view of the database.
 *
 * [doses] is a window, not the full table: every `PENDING` dose plus terminal
 * doses inside the repository's retention window. Old terminal rows are not
 * represented; mutations that must reach them (aged missed actions) resolve by
 * id at the write seam.
 */
data class Snapshot(
    val pills: List<Pill> = emptyList(),
    val rules: List<AlarmRule> = emptyList(),
    val doses: List<Dose> = emptyList(),
    val corruptRows: Int = 0,
    val corruptRuleIds: Set<Long> = emptySet(),
    val corruptPillIds: Set<Long> = emptySet(),
    val corruptUnattributed: Boolean = false,
) {
    /**
     * Rules whose pending doses must not be cleaned while corruption exists.
     *
     * A corrupt row can hide the rule that would explain a stale dose, so the
     * runtime pauses cleanup only for implicated rules. Returns null when the
     * corrupt row's owner cannot be read; callers then fall back to skipping
     * all stale cleanup (fail safe).
     */
    fun suspectRuleIds(): Set<Long>? {
        if (corruptUnattributed) return null
        if (corruptRows == 0) return emptySet()
        return buildSet {
            addAll(corruptRuleIds)
            if (corruptPillIds.isNotEmpty()) {
                rules
                    .filter { it.pillId in corruptPillIds }
                    .forEach { add(it.id) }
            }
        }
    }
}
