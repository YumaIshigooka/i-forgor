package es.ishigooka.iforgor.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.DoseStatus
import java.time.Instant

/** The one displayed state of a day row; decided in the read model, not the UI. */
enum class DayState { UPCOMING, PENDING, SNOOZED, MISSED, TAKEN, SKIPPED }

/** Derives the displayed state once for a dose row. */
fun dayStateOf(
    status: DoseStatus,
    snoozedUntil: Instant?,
): DayState =
    when {
        status == DoseStatus.PENDING && snoozedUntil != null -> DayState.SNOOZED
        status == DoseStatus.PENDING -> DayState.PENDING
        status == DoseStatus.MISSED -> DayState.MISSED
        status == DoseStatus.TAKEN -> DayState.TAKEN
        status == DoseStatus.SKIPPED -> DayState.SKIPPED
        else -> error("unknown dose status $status")
    }

/** The label for a day row. */
@Composable
fun dayStateLabel(state: DayState): String =
    when (state) {
        DayState.UPCOMING -> stringResource(R.string.history_status_upcoming)
        DayState.PENDING -> stringResource(R.string.history_status_pending)
        DayState.SNOOZED -> stringResource(R.string.history_status_snoozed)
        DayState.MISSED -> stringResource(R.string.history_status_missed)
        DayState.TAKEN -> stringResource(R.string.history_status_taken)
        DayState.SKIPPED -> stringResource(R.string.history_status_skipped)
    }
