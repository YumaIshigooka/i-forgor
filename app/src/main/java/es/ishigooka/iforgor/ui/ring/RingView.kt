package es.ishigooka.iforgor.ui.ring

import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Snapshot

/**
 * The ring screen's read model, derived once from the snapshot.
 *
 * [pendingDoses] is every pending dose, not just the ringing ones: R2
 * supersession is global, so the warning must see the whole schedule.
 */
data class RingView(
    val doses: List<Dose>,
    val pills: Map<Long, Pill>,
    val pendingDoses: List<Dose>,
)

fun ringView(
    snapshot: Snapshot,
    doseIds: List<Long>,
): RingView? {
    val doses = snapshot.doses.filter { it.id in doseIds }
    if (doses.isEmpty()) return null
    return RingView(
        doses = doses,
        pills = snapshot.pills.associateBy { it.id },
        pendingDoses = snapshot.doses.filter { it.status == DoseStatus.PENDING },
    )
}
