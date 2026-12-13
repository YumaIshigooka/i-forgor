package es.ishigooka.iforgor.ui.pills

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.WriteKind
import es.ishigooka.iforgor.alarm.WriteState
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import es.ishigooka.iforgor.ui.permissions.PermissionCard
import es.ishigooka.iforgor.ui.permissions.Permissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/** The home screen: permission state, the pill list and the delete confirmation. */
@Composable
fun PillsScreen(
    repository: PillsRepository,
    pillWrites: PillWriteController,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Long) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by repository.snapshot.collectAsState()
    val clock = rememberClock()
    val overview = remember(snapshot, clock) { pillsOverview(snapshot, clock.now, clock.zone) }
    val writeState by pillWrites.state.collectAsState()
    var loadState by remember { mutableStateOf(LoadState.Loading) }
    var retry by remember { mutableIntStateOf(0) }
    var pendingDeleteId by rememberSaveable { mutableLongStateOf(-1L) }

    LaunchedEffect(retry) {
        loadState = LoadState.Loading
        loadState =
            try {
                repository.refresh()
                LoadState.Loaded
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                LoadState.Failed
            }
    }

    LaunchedEffect(writeState) {
        val state = writeState
        if (state is WriteState.Saved && state.kind == WriteKind.DELETE) {
            pillWrites.consume()
        }
    }

    val showLoading =
        loadState == LoadState.Loading && snapshot.pills.isEmpty() && snapshot.doses.isEmpty()
    val deleteFailed = (writeState as? WriteState.Failed)?.kind == WriteKind.DELETE
    val pendingDelete = overview.pills.firstOrNull { it.pill.id == pendingDeleteId }?.pill

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.app_status),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onSettings) {
                    Text(stringResource(R.string.action_settings))
                }
            }
        }
        if (!permissions.allGranted) {
            item {
                PermissionCard(
                    permissions = permissions,
                    onNotifications = onRequestNotifications,
                    onExactAlarms = onRequestExactAlarms,
                    onFullScreen = onRequestFullScreen,
                )
            }
        }
        if (deleteFailed) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.error_delete),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { pillWrites.consume() }) {
                        Text(stringResource(R.string.action_dismiss))
                    }
                }
            }
        }
        if (loadState == LoadState.Failed) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.pills_load_failed),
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
        if (overview.corruptRows > 0) {
            item {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.pills_corrupt_rows,
                            overview.corruptRows,
                            overview.corruptRows,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.pills_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier =
                        Modifier
                            .weight(1f)
                            .semantics { heading() },
                )
                Button(onClick = onAdd) {
                    Text(stringResource(R.string.pill_add))
                }
            }
        }
        when {
            showLoading -> {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            loadState == LoadState.Failed -> Unit

            overview.pills.isEmpty() -> {
                item { EmptyPills(onAdd = onAdd) }
            }

            else -> {
                items(overview.pills, key = { it.pill.id }) { row ->
                    PillRow(
                        pill = row.pill,
                        status = row.status,
                        now = clock.now,
                        zone = clock.zone,
                        onEdit = { onEdit(row.pill.id) },
                        onDelete = { pendingDeleteId = row.pill.id },
                    )
                }
            }
        }
    }

    pendingDelete?.let { pill ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = -1L },
            title = { Text(stringResource(R.string.pill_delete_title, pill.name)) },
            text = { Text(stringResource(R.string.pill_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteId = -1L
                        pillWrites.delete(pill.id)
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = -1L }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun PillRow(
    pill: Pill,
    status: PillStatus,
    now: Instant,
    zone: ZoneId,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val deleteLabel = stringResource(R.string.pill_delete_label, pill.name)
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(
                    onClickLabel = stringResource(R.string.pill_edit, pill.name),
                    role = Role.Button,
                    onClick = onEdit,
                ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(text = pill.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = statusLabel(status = status, now = now, zone = zone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = details(pill),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onDelete,
                modifier = Modifier.semantics { contentDescription = deleteLabel },
            ) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }
}

@Composable
private fun statusLabel(
    status: PillStatus,
    now: Instant,
    zone: ZoneId,
): String =
    when (status) {
        PillStatus.Paused -> stringResource(R.string.pill_paused)
        PillStatus.DueNow -> stringResource(R.string.pill_due_now)
        PillStatus.None -> stringResource(R.string.pill_no_upcoming)
        is PillStatus.Next -> nextLabel(at = status.at, now = now, zone = zone)
    }

@Composable
private fun nextLabel(
    at: Instant,
    now: Instant,
    zone: ZoneId,
): String {
    val nextDateTime = at.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val time = rememberTimeFormat().format(nextDateTime.toLocalTime())
    return when (nextDateTime.toLocalDate()) {
        today -> stringResource(R.string.pill_next_today, time)
        today.plusDays(1) -> stringResource(R.string.pill_next_tomorrow, time)
        else -> stringResource(R.string.pill_next_other, formatDate(nextDateTime.toLocalDate()), time)
    }
}

@Composable
private fun details(pill: Pill): String =
    listOfNotNull(
        pill.strength?.takeIf { it.isNotBlank() },
        pluralStringResource(R.plurals.pill_units, pill.unitsPerDose, pill.unitsPerDose),
    ).joinToString(" · ")

@Composable
private fun EmptyPills(onAdd: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.pills_empty_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.pills_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onAdd) {
                Text(stringResource(R.string.pill_add))
            }
        }
    }
}

/**
 * The app shell's clock: re-reads wall time and the zone every tick, so the
 * list labels follow midnight, a snooze or a timezone change without the
 * composable deciding what "next" means.
 */
@Composable
private fun rememberClock(): ClockTick {
    var tick by remember { mutableStateOf(ClockTick.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_TICK_MILLIS)
            tick = ClockTick.now()
        }
    }
    return tick
}

private data class ClockTick(
    val now: Instant,
    val zone: ZoneId,
) {
    companion object {
        fun now(): ClockTick = ClockTick(Instant.now(), ZoneId.systemDefault())
    }
}

private enum class LoadState { Loading, Loaded, Failed }

private const val CLOCK_TICK_MILLIS = 30_000L
