package es.ishigooka.iforgor.ui.pills

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.DoseActionState
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.ui.calendar.CalendarSection
import es.ishigooka.iforgor.ui.calendar.calendarGrid
import es.ishigooka.iforgor.ui.calendar.calendarMonth
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.rememberClockTick
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import es.ishigooka.iforgor.ui.history.DayIndex
import es.ishigooka.iforgor.ui.history.DayRow
import es.ishigooka.iforgor.ui.history.DayState
import es.ishigooka.iforgor.ui.history.PillLabel
import es.ishigooka.iforgor.ui.history.dayRows
import es.ishigooka.iforgor.ui.history.dayStateLabel
import es.ishigooka.iforgor.ui.permissions.PermissionCard
import es.ishigooka.iforgor.ui.permissions.Permissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/**
 * The home screen: permissions, the month calendar, the selected day's agenda
 * and, for today, the pills that are not scheduled today.
 *
 * The list is occurrence-based, not pill-based: a pill with several reminders
 * on a day contributes several rows, each with its own state. Today's rows keep
 * the take flow and edit on row tap; other days are read from the selected-day
 * action policy and confirm an edit before it touches history.
 */
@Composable
fun PillsScreen(
    repository: PillsRepository,
    actions: DoseActionController,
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
    val clock = rememberClockTick()
    val timeFormat = rememberTimeFormat()
    val today = clock.now.atZone(clock.zone).toLocalDate()
    val locale = remember { Locale.getDefault() }
    val agenda = remember(snapshot, clock.now, clock.zone) { pillAgenda(snapshot, clock.now, clock.zone) }
    val pillsById = remember(snapshot.pills) { snapshot.pills.associateBy { it.id } }
    val actionState by actions.state.collectAsState()
    val actionRevision by actions.revision.collectAsState()
    val busy = actionState is DoseActionState.Running
    val actionError =
        when (actionState) {
            is DoseActionState.Rejected -> stringResource(R.string.history_action_rejected)
            is DoseActionState.Failed -> stringResource(R.string.history_action_failed)
            else -> null
        }
    var loadState by remember { mutableStateOf(LoadState.Loading) }
    var retry by remember { mutableIntStateOf(0) }
    var visibleMonth by rememberSaveable { mutableStateOf(YearMonth.from(today)) }
    var selectedDate by rememberSaveable { mutableStateOf(today) }
    var followToday by rememberSaveable { mutableStateOf(true) }
    var monthLoad by remember { mutableStateOf<MonthLoad>(MonthLoad.Loading) }
    var monthRetry by remember { mutableIntStateOf(0) }
    var actionReload by remember { mutableIntStateOf(0) }
    var pendingAction by remember { mutableStateOf<PendingDayAction?>(null) }
    val grid = remember(visibleMonth, locale) { calendarGrid(visibleMonth, locale) }

    LaunchedEffect(retry) {
        loadState = LoadState.Loading
        loadState =
            try {
                repository.refresh()
                ensureActive()
                LoadState.Loaded
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                LoadState.Failed
            }
    }

    LaunchedEffect(actionRevision) {
        if (actionRevision > 0) actionReload++
    }

    LaunchedEffect(grid, today, snapshot, monthRetry, actionReload) {
        val current = monthLoad
        if (current !is MonthLoad.Loaded || current.month != grid.month) {
            monthLoad = MonthLoad.Loading
        }
        monthLoad =
            try {
                val doses = repository.dosesBetween(grid.start, grid.end)
                ensureActive()
                MonthLoad.Loaded(grid.month, doses)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                MonthLoad.Failed(grid.month)
            }
    }

    LaunchedEffect(today) {
        if (followToday && (selectedDate != today || visibleMonth != YearMonth.from(today))) {
            selectedDate = today
            visibleMonth = YearMonth.from(today)
        }
    }

    val showLoading =
        loadState == LoadState.Loading && snapshot.pills.isEmpty() && snapshot.doses.isEmpty()
    val take: (DayRow) -> Unit = { row ->
        if (!busy) actions.perform(DoseAction.TAKE, row.target)
    }

    val loadedMonth = (monthLoad as? MonthLoad.Loaded)?.takeIf { it.month == visibleMonth }
    val monthFailed = (monthLoad as? MonthLoad.Failed)?.month == visibleMonth
    val monthDoses = loadedMonth?.doses
    val calendarDoses =
        remember(monthDoses, snapshot.doses, today) {
            monthDoses?.let { doses ->
                doses.filter { it.localDate != today } +
                    snapshot.doses.filter { it.localDate == today }
            }
        }
    val dayIndex =
        remember(calendarDoses, pillsById, snapshot.rules, clock.zone) {
            calendarDoses?.let { DayIndex(it, pillsById, snapshot.rules, clock.zone) }
        }
    val calendar =
        remember(grid, dayIndex, today, clock.now) {
            dayIndex?.let { calendarMonth(grid, it, today, clock.now) }
        }
    val selectedIsToday = selectedDate == today
    val selectedRows =
        remember(selectedIsToday, agenda.today, dayIndex, selectedDate, today, clock.now) {
            if (selectedIsToday) {
                agenda.today
            } else {
                dayIndex?.let { dayRows(it, selectedDate, today, clock.now) }.orEmpty()
            }
        }
    val rowsKnown = selectedIsToday || dayIndex != null
    val selectDate: (LocalDate) -> Unit = { date ->
        selectedDate = date
        visibleMonth = YearMonth.from(date)
        followToday = date == today
        pendingAction = null
    }
    val goToMonth: (YearMonth) -> Unit = { month ->
        visibleMonth = month
        val dates = calendarGrid(month, locale).dates
        if (selectedDate !in dates) {
            selectedDate = if (month == YearMonth.from(today)) today else month.atDay(1)
        }
        followToday = selectedDate == today
        pendingAction = null
    }
    val goToToday: () -> Unit = {
        selectedDate = today
        visibleMonth = YearMonth.from(today)
        followToday = true
        pendingAction = null
    }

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
        if (agenda.corruptRows > 0) {
            item {
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.pills_corrupt_rows,
                            agenda.corruptRows,
                            agenda.corruptRows,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            CalendarSection(
                grid = grid,
                month = calendar,
                failed = monthFailed,
                selectedDate = selectedDate,
                today = today,
                onSelectDate = selectDate,
                onPreviousMonth = { goToMonth(visibleMonth.minusMonths(1)) },
                onNextMonth = { goToMonth(visibleMonth.plusMonths(1)) },
                onRetry = { monthRetry++ },
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (selectedIsToday) stringResource(R.string.pills_title) else formatDate(selectedDate),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!selectedIsToday) {
                    TextButton(
                        onClick = goToToday,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(R.string.action_today))
                    }
                }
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

            selectedIsToday && snapshot.pills.isEmpty() -> {
                item {
                    EmptyPills(onAdd = onAdd)
                }
            }

            !rowsKnown -> {
                if (monthFailed) {
                    item {
                        Text(
                            text = stringResource(R.string.calendar_day_load_failed),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            selectedIsToday -> {
                if (agenda.today.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.pills_nothing_due_today),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(agenda.today, key = { it.key }) { row ->
                    AgendaRow(
                        row = row,
                        pill = pillsById[row.pillId],
                        timeFormat = timeFormat,
                        zone = clock.zone,
                        busy = busy,
                        onEdit = { onEdit(row.pillId) },
                        onTake = { take(row) },
                    )
                }
                if (agenda.notDue.isNotEmpty()) {
                    item {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Text(
                            text = stringResource(R.string.pills_not_due_today),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    items(agenda.notDue, key = { "not-due-${it.pill.id}" }) { overview ->
                        NotDuePillRow(
                            overview = overview,
                            now = clock.now,
                            zone = clock.zone,
                            onEdit = { onEdit(overview.pill.id) },
                        )
                    }
                }
            }

            selectedRows.isEmpty() -> {
                item {
                    Text(
                        text = stringResource(R.string.calendar_nothing_on_day),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            else -> {
                items(selectedRows, key = { "selected-${it.key}" }) { row ->
                    SelectedDayDoseRow(
                        row = row,
                        pill = pillsById[row.pillId],
                        timeFormat = timeFormat,
                        zone = clock.zone,
                        busy = busy,
                        onAction = { action ->
                            pendingAction = PendingDayAction(selectedDate, row, action)
                        },
                    )
                }
            }
        }
    }

    pendingAction?.let { pending ->
        PendingDayActionDialog(
            pending = pending,
            busy = busy,
            onConfirm = {
                pendingAction = null
                actions.perform(pending.action, pending.row.target)
            },
            onDismiss = {
                if (!busy) pendingAction = null
            },
        )
    }
}

@Composable
private fun AgendaRow(
    row: DayRow,
    pill: Pill?,
    timeFormat: TimeFormat,
    zone: ZoneId,
    busy: Boolean,
    onEdit: () -> Unit,
    onTake: () -> Unit,
) {
    val taken = row.state == DayState.TAKEN
    val time = timeFormat.format(row.dueAt.atZone(zone).toLocalTime())
    val pillName = pillLabelText(row.pillLabel)
    val pillDetails = if (pill != null) details(pill) else ""
    val stateLabel = dayStateLabel(row.state)
    val editLabel = stringResource(R.string.pill_edit, pillName)
    val takeLabel = stringResource(R.string.pills_take_description, pillName, time)
    val takenLabel = stringResource(R.string.pills_taken_description, pillName, time)
    val canTake = row.actions.contains(DoseAction.TAKE)

    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = editLabel, role = Role.Button, onClick = onEdit),
        border = if (taken) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = time,
                style = MaterialTheme.typography.titleMedium,
                color =
                    if (taken) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                modifier = Modifier.widthIn(min = 64.dp),
            )
            Column(
                modifier = Modifier.weight(1f).padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = pillName,
                    style = MaterialTheme.typography.titleMedium,
                    color =
                        if (taken) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                )
                if (pillDetails.isNotEmpty()) {
                    Text(
                        text = pillDetails,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                taken -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.semantics { contentDescription = takenLabel },
                    ) {
                        Text(stringResource(R.string.notification_taken))
                    }
                }

                canTake -> {
                    Button(
                        onClick = onTake,
                        enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = takeLabel },
                    ) {
                        Text(stringResource(R.string.action_take))
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedDayDoseRow(
    row: DayRow,
    pill: Pill?,
    timeFormat: TimeFormat,
    zone: ZoneId,
    busy: Boolean,
    onAction: (DoseAction) -> Unit,
) {
    val time = timeFormat.format(row.dueAt.atZone(zone).toLocalTime())
    val pillName = pillLabelText(row.pillLabel)
    val pillDetails = if (pill != null) details(pill) else ""
    val stateLabel = dayStateLabel(row.state)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = time,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.widthIn(min = 64.dp),
                )
                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = pillName,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (pillDetails.isNotEmpty()) {
                        Text(
                            text = pillDetails,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (row.actions.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.actions.forEach { action ->
                        val label = dayActionLabel(action, row.late)
                        val description =
                            stringResource(R.string.calendar_action_content, label, pillName, time)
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
private fun pillLabelText(label: PillLabel): String =
    when (label) {
        is PillLabel.Named -> label.name
        PillLabel.Deleted -> stringResource(R.string.pill_deleted)
    }

@Composable
private fun dayActionLabel(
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
private fun PendingDayActionDialog(
    pending: PendingDayAction,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val pillName = pillLabelText(pending.row.pillLabel)
    val date = formatDate(pending.date)
    val message =
        when (pending.action) {
            DoseAction.TAKE -> stringResource(R.string.calendar_confirm_take, pillName, date)
            DoseAction.SKIP -> stringResource(R.string.calendar_confirm_skip, pillName, date)
            DoseAction.SNOOZE -> stringResource(R.string.calendar_confirm_snooze, pillName, date)
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calendar_confirm_title)) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(dayActionLabel(pending.action, pending.row.late))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun NotDuePillRow(
    overview: PillOverview,
    now: Instant,
    zone: ZoneId,
    onEdit: () -> Unit,
) {
    val pill = overview.pill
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
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = pill.name,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = statusLabel(overview.status, now, zone),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = details(pill),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

private enum class LoadState { Loading, Loaded, Failed }

private sealed interface MonthLoad {
    data object Loading : MonthLoad

    data class Loaded(
        val month: YearMonth,
        val doses: List<Dose>,
    ) : MonthLoad

    data class Failed(
        val month: YearMonth,
    ) : MonthLoad
}

private data class PendingDayAction(
    val date: LocalDate,
    val row: DayRow,
    val action: DoseAction,
)
