package es.ishigooka.iforgor.ui.history

import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill

/** How a history row names its pill. */
sealed interface PillLabel {
    data class Named(
        val name: String,
    ) : PillLabel

    data object Deleted : PillLabel
}

/**
 * The one name rule for a dose row: the live pill name, then the name archived
 * when the pill was deleted, then the deleted-pill label (P8).
 */
fun pillLabel(
    dose: Dose,
    pills: Map<Long, Pill>,
): PillLabel =
    pills[dose.pillId]?.name?.let(PillLabel::Named)
        ?: dose.archivedPillName?.let(PillLabel::Named)
        ?: PillLabel.Deleted
