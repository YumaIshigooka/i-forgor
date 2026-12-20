package es.ishigooka.iforgor.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.DoseActionState
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.rememberClockTick
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId

/**
 * Today's doses and the last [DEFAULT_HISTORY_DAYS] days, one row per dose.
 *
 * The snapshot is the single source: its doses are already windowed by
 * [historyView]. Actions go through the app-scoped [DoseActionController] and
 * the same runtime entry points as the ring screen; there is no bulk action
 * (H5). Missing days are shown as a counted gap instead of being backfilled (O3).
 */
@Composable
fun HistoryScreen(
    repository: PillsRepository,
    actions: DoseActionController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by repository.snapshot.collectAsState()
    val clock = rememberClockTick()
    val zone = clock.zone
    val today = clock.now.atZone(zone).toLocalDate()
    val timeFormat = rememberTimeFormat()
    val actionState by actions.state.collectAsState()
    val busy = actionState is DoseActionState.Running
    var loaded by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }

    LaunchedEffect(retry) {
        loadFailed =
            try {
                repository.refresh()
                false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                true
            }
        loaded = true
    }
    val view =
        remember(snapshot.doses, snapshot.pills, snapshot.rules, today, clock.now, zone) {
            historyView(
                doses = snapshot.doses,
                pills = snapshot.pills.associateBy { it.id },
                today = today,
                now = clock.now,
                rules = snapshot.rules,
                zone = zone,
            )
        }
    val actionError =
        when (actionState) {
            is DoseActionState.Rejected -> stringResource(R.string.history_action_rejected)
            is DoseActionState.Failed -> stringResource(R.string.history_action_failed)
            else -> null
        }

    val dispatch: (DoseAction, Long) -> Unit = { action, doseId ->
        when (action) {
            DoseAction.TAKE -> actions.take(doseId)
            DoseAction.SKIP -> actions.skip(doseId)
            DoseAction.SNOOZE -> actions.snooze(doseId)
        }
    }
    val dispatchToday: (TodayRow, DoseAction) -> Unit = { row, action ->
        val dose = row.dose
        if (dose != null) {
            dispatch(action, dose.id)
        } else {
            val ruleId = row.ruleId
            if (ruleId != null) {
                when (action) {
                    DoseAction.TAKE -> actions.takeScheduled(ruleId, row.scheduledAt)
                    DoseAction.SKIP -> actions.skipScheduled(ruleId, row.scheduledAt)
                    DoseAction.SNOOZE -> Unit
                }
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.history_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { heading() },
                )
                TextButton(onClick = onClose, enabled = !busy) {
                    Text(stringResource(R.string.action_back))
                }
            }
        }
        if (actionError != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = actionError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { actions.consume() }) {
                        Text(stringResource(R.string.action_dismiss))
                    }
                }
            }
        }
        when {
            loadFailed -> {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.history_load_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { retry++ }) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
            }

            !loaded && snapshot.doses.isEmpty() -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            view.today.isEmpty() && view.days.isEmpty() -> {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.history_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.history_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            else -> {
                item {
                    Text(
                        text = stringResource(R.string.history_today),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                if (view.today.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.history_nothing_today),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(view.today, key = { it.key }) { row ->
                        DoseCard(
                            pillName = row.pillName,
                            dueAt = row.dueAt,
                            status = row.status,
                            actions = row.actions,
                            late = row.late,
                            timeFormat = timeFormat,
                            zone = zone,
                            busy = busy,
                            onAction = { action -> dispatchToday(row, action) },
                        )
                    }
                }
                if (view.days.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.history_past),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    view.days.forEach { day ->
                        if (day.gapBefore > 0) {
                            item(key = "gap-${day.date}") {
                                Text(
                                    text =
                                        pluralStringResource(
                                            R.plurals.history_gap_days,
                                            day.gapBefore,
                                            day.gapBefore,
                                        ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        item(key = "day-${day.date}") {
                            Text(
                                text = formatDate(day.date),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        items(day.rows, key = { "dose-${it.dose.id}" }) { row ->
                            DoseCard(
                                pillName = row.pillName,
                                dueAt = row.dose.dueAt,
                                status = row.dose.status,
                                actions = row.actions,
                                late = row.late,
                                timeFormat = timeFormat,
                                zone = zone,
                                busy = busy,
                                onAction = { action -> dispatch(action, row.dose.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DoseCard(
    pillName: String?,
    dueAt: Instant,
    status: DoseStatus?,
    actions: List<DoseAction>,
    late: Boolean,
    timeFormat: TimeFormat,
    zone: ZoneId,
    busy: Boolean,
    onAction: (DoseAction) -> Unit,
) {
    val time = timeFormat.format(dueAt.atZone(zone).toLocalTime())
    val pillLabel = pillName ?: stringResource(R.string.history_unknown_pill)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = time,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = statusLabel(status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (actions.isNotEmpty()) {
                Row {
                    actions.forEach { action ->
                        val label = actionLabel(action, late = late)
                        val description =
                            stringResource(R.string.history_action_content, label, pillLabel, time)
                        TextButton(
                            onClick = { onAction(action) },
                            enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = description },
                        ) {
                            Text(label)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun actionLabel(
    action: DoseAction,
    late: Boolean,
): String =
    when (action) {
        DoseAction.TAKE ->
            stringResource(
                if (late) R.string.notification_taken_late else R.string.notification_taken,
            )

        DoseAction.SKIP -> stringResource(R.string.notification_skip)
        DoseAction.SNOOZE -> stringResource(R.string.action_snooze)
    }

@Composable
private fun statusLabel(status: DoseStatus?): String =
    when (status) {
        null -> stringResource(R.string.history_status_upcoming)
        DoseStatus.PENDING -> stringResource(R.string.history_status_pending)
        DoseStatus.TAKEN -> stringResource(R.string.history_status_taken)
        DoseStatus.SKIPPED -> stringResource(R.string.history_status_skipped)
        DoseStatus.MISSED -> stringResource(R.string.history_status_missed)
    }
