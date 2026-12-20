package es.ishigooka.iforgor.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.DoseStatus
import java.time.Instant

/** The one displayed state of a Today row; decided in the read model, not the UI. */
enum class TodayState { UPCOMING, PENDING, SNOOZED, MISSED, TAKEN, SKIPPED }

/** Derives the displayed state once for a dose row. */
fun todayStateOf(
    status: DoseStatus,
    snoozedUntil: Instant?,
): TodayState =
    when {
        status == DoseStatus.PENDING && snoozedUntil != null -> TodayState.SNOOZED
        status == DoseStatus.PENDING -> TodayState.PENDING
        status == DoseStatus.MISSED -> TodayState.MISSED
        status == DoseStatus.TAKEN -> TodayState.TAKEN
        status == DoseStatus.SKIPPED -> TodayState.SKIPPED
        else -> error("unknown dose status $status")
    }

/** The shared label for both the agenda and the History Today section. */
@Composable
fun todayStateLabel(state: TodayState): String =
    when (state) {
        TodayState.UPCOMING -> stringResource(R.string.history_status_upcoming)
        TodayState.PENDING -> stringResource(R.string.history_status_pending)
        TodayState.SNOOZED -> stringResource(R.string.history_status_snoozed)
        TodayState.MISSED -> stringResource(R.string.history_status_missed)
        TodayState.TAKEN -> stringResource(R.string.history_status_taken)
        TodayState.SKIPPED -> stringResource(R.string.history_status_skipped)
    }
