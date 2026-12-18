package es.ishigooka.iforgor.ui.widget

import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.domain.DoseStatus
import java.time.Instant

data class WidgetDose(
    val doseId: Long,
    val pillName: String?,
    val dueAt: Instant,
)

data class WidgetState(
    val doses: List<WidgetDose> = emptyList(),
)

/**
 * The next pending doses for the widget, ordered by effective due time.
 *
 * [Snapshot.doses] already holds every pending dose (retention never drops
 * them), so the widget never needs its own read or query. Terminal doses are
 * not shown; the list is capped because a home-screen cell is small.
 */
fun widgetState(
    snapshot: Snapshot,
    limit: Int = WIDGET_DOSE_LIMIT,
): WidgetState {
    val pills = snapshot.pills.associateBy { it.id }
    val doses =
        snapshot.doses
            .asSequence()
            .filter { it.status == DoseStatus.PENDING }
            .sortedWith(compareBy({ it.dueAt }, { it.id }))
            .take(limit)
            .map { dose ->
                WidgetDose(
                    doseId = dose.id,
                    pillName = pills[dose.pillId]?.name,
                    dueAt = dose.dueAt,
                )
            }.toList()
    return WidgetState(doses = doses)
}

const val WIDGET_DOSE_LIMIT: Int = 2
