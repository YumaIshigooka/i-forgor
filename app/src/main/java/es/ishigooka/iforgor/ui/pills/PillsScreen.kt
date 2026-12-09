package es.ishigooka.iforgor.ui.pills

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.ScheduleEditor
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.permissions.PermissionCard
import es.ishigooka.iforgor.ui.permissions.Permissions
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The home screen: permission state, the pill list and the delete confirmation. */
@Composable
fun PillsScreen(
    repository: PillsRepository,
    scheduleEditor: ScheduleEditor,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by repository.snapshot.collectAsState()
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<Pill?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val now = remember(snapshot) { Instant.now() }
    val pills = remember(snapshot) { snapshot.pills.sortedBy { it.name.lowercase() } }
    val rulesByPill = remember(snapshot) { snapshot.rules.groupBy { it.pillId } }

    LaunchedEffect(Unit) { repository.refresh() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
        if (snapshot.corruptRows > 0) {
            item {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.pills_corrupt_rows,
                            snapshot.corruptRows,
                            snapshot.corruptRows,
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
        if (pills.isEmpty()) {
            item { EmptyPills(onAdd = onAdd) }
        } else {
            items(pills, key = { it.id }) { pill ->
                PillRow(
                    pill = pill,
                    rules = rulesByPill[pill.id].orEmpty(),
                    now = now,
                    zone = zone,
                    onEdit = { onEdit(pill.id) },
                    onDelete = { pendingDelete = pill },
                )
            }
        }
    }

    pendingDelete?.let { pill ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.pill_delete_title, pill.name)) },
            text = { Text(stringResource(R.string.pill_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        scope.launch { scheduleEditor.deletePill(pill.id) }
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun PillRow(
    pill: Pill,
    rules: List<AlarmRule>,
    now: Instant,
    zone: ZoneId,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val paused = isPaused(pill, rules)
    val next = if (paused) null else nextReminder(rules, now, zone)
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
                    text = reminderLabel(paused = paused, next = next, now = now, zone = zone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = details(pill),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }
}

@Composable
private fun reminderLabel(
    paused: Boolean,
    next: Instant?,
    now: Instant,
    zone: ZoneId,
): String {
    if (paused) return stringResource(R.string.pill_paused)
    if (next == null) return stringResource(R.string.pill_no_upcoming)
    val timeFormatter = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    val dateFormatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val nextDateTime = next.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val time = timeFormatter.format(nextDateTime)
    return when (nextDateTime.toLocalDate()) {
        today -> stringResource(R.string.pill_next_today, time)
        today.plusDays(1) -> stringResource(R.string.pill_next_tomorrow, time)
        else -> stringResource(R.string.pill_next_other, dateFormatter.format(nextDateTime), time)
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
