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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.DoseActionState
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.rememberClockTick
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/**
 * Today's doses and the last [DEFAULT_HISTORY_DAYS] days, one row per dose.
 *
 * Actions go through [DoseActionController] (app-scoped) and the same runtime
 * entry points as the ring screen; there is no bulk action (H5). Missing days
 * are shown as a counted gap instead of being backfilled (O3).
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
    var history by remember { mutableStateOf<List<Dose>>(emptyList()) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var loadFailed by rememberSaveable { mutableStateOf(false) }
    var retry by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) { repository.refresh() }
    LaunchedEffect(today, snapshot, retry) {
        loadFailed =
            try {
                history =
                    repository.dosesBetween(
                        from = today.minusDays(DEFAULT_HISTORY_DAYS.toLong()),
                        to = today,
                    )
                false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                true
            }
        loaded = true
    }
    val view =
        remember(history, snapshot.pills, today, clock.now) {
            historyView(
                doses = history,
                pills = snapshot.pills.associateBy { it.id },
                today = today,
                now = clock.now,
            )
        }

    LaunchedEffect(actionState) {
        if (actionState is DoseActionState.Applied) actions.consume()
    }
    val actionFailed =
        actionState is DoseActionState.Rejected || actionState is DoseActionState.Failed

    val dispatch: (DoseAction, Long) -> Unit = { action, doseId ->
        when (action) {
            DoseAction.TAKE -> actions.take(doseId)
            DoseAction.SKIP -> actions.skip(doseId)
            DoseAction.SNOOZE -> actions.snooze(doseId)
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
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.action_back))
                }
            }
        }
        if (actionFailed) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.history_action_failed),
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
            !loaded -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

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
                    items(view.today, key = { "today-${it.dose.id}" }) { row ->
                        DoseCard(
                            row = row,
                            timeFormat = timeFormat,
                            zone = zone,
                            busy = busy,
                            onAction = dispatch,
                        )
                    }
                }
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
                        )
                    }
                    items(day.rows, key = { "dose-${it.dose.id}" }) { row ->
                        DoseCard(
                            row = row,
                            timeFormat = timeFormat,
                            zone = zone,
                            busy = busy,
                            onAction = dispatch,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DoseCard(
    row: DoseRow,
    timeFormat: TimeFormat,
    zone: ZoneId,
    busy: Boolean,
    onAction: (DoseAction, Long) -> Unit,
) {
    val dose = row.dose
    val time = timeFormat.format(dose.dueAt.atZone(zone).toLocalTime())

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.pillName ?: stringResource(R.string.history_unknown_pill),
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
                text = statusLabel(dose.status),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (row.actions.isNotEmpty()) {
                Row {
                    if (DoseAction.TAKE in row.actions) {
                        TextButton(
                            onClick = { onAction(DoseAction.TAKE, dose.id) },
                            enabled = !busy,
                        ) {
                            Text(
                                stringResource(
                                    if (dose.status == DoseStatus.MISSED) {
                                        R.string.notification_taken_late
                                    } else {
                                        R.string.notification_taken
                                    },
                                ),
                            )
                        }
                    }
                    if (DoseAction.SKIP in row.actions) {
                        TextButton(
                            onClick = { onAction(DoseAction.SKIP, dose.id) },
                            enabled = !busy,
                        ) {
                            Text(stringResource(R.string.notification_skip))
                        }
                    }
                    if (DoseAction.SNOOZE in row.actions) {
                        TextButton(
                            onClick = { onAction(DoseAction.SNOOZE, dose.id) },
                            enabled = !busy,
                        ) {
                            Text(stringResource(R.string.action_snooze))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun statusLabel(status: DoseStatus): String =
    when (status) {
        DoseStatus.PENDING -> stringResource(R.string.history_status_pending)
        DoseStatus.TAKEN -> stringResource(R.string.history_status_taken)
        DoseStatus.SKIPPED -> stringResource(R.string.history_status_skipped)
        DoseStatus.MISSED -> stringResource(R.string.history_status_missed)
    }
