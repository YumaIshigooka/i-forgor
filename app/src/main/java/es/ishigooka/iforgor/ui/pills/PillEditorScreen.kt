package es.ishigooka.iforgor.ui.pills

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.WriteKind
import es.ishigooka.iforgor.alarm.WriteOutcome
import es.ishigooka.iforgor.alarm.WriteState
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.courseWindow
import es.ishigooka.iforgor.ui.common.SnapshotReadState
import es.ishigooka.iforgor.ui.common.SnapshotSession
import es.ishigooka.iforgor.ui.common.TimeFormat
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.formatDay
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import java.time.LocalTime

/**
 * Create or edit one pill.
 *
 * The write is handed to an app-scoped [PillWriteController], so leaving this
 * screen can never cancel the reconcile after the commit. The controller's
 * outcome closes the editor on success, adopts the new pill id after a partial
 * reconcile, and keeps the draft for a retry after a failure.
 */
@Composable
fun PillEditorScreen(
    pillId: Long?,
    snapshotSource: SnapshotSource,
    pillWrites: PillWriteController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snapshotSession = remember(snapshotSource, scope) { SnapshotSession(snapshotSource, scope) }
    val snapshot by snapshotSession.snapshot.collectAsState()
    val readState by snapshotSession.readState.collectAsState()
    val writeState by pillWrites.state.collectAsState()
    val kind = writeState.kind
    val pill = pillId?.let { id -> snapshot.pills.firstOrNull { it.id == id } }

    LaunchedEffect(writeState.outcome) {
        if (writeState.closesEditor()) {
            pillWrites.consume()
            onClose()
        }
    }

    val busy = writeState.running
    val formError = writeState.formErrorMessage()?.let { stringResource(it) }
    val adoptId = writeState.adoptPillId()
    val deleteUnarmed = writeState.isDeleteUnarmed()

    when {
        deleteUnarmed -> {
            EditorMessage(
                message = stringResource(R.string.error_delete_not_armed),
                onClose = {
                    pillWrites.consume()
                    onClose()
                },
                modifier = modifier,
            )
        }

        pillId == null -> {
            EditorForm(
                initial = PillDraft.blank(),
                saveKey = null,
                pillWrites = pillWrites,
                busy = busy,
                error = formError,
                adoptId = adoptId,
                onClose = onClose,
                modifier = modifier,
            )
        }

        readState == SnapshotReadState.Loading -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        readState == SnapshotReadState.Failed -> {
            EditorMessage(
                message = stringResource(R.string.editor_load_failed),
                onClose = onClose,
                modifier = modifier,
            )
        }

        pill == null &&
            (
                writeState.closesEditor() ||
                    (writeState.running && kind == WriteKind.DELETE)
            ) -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        pill == null -> {
            EditorMessage(
                message = stringResource(R.string.editor_not_found),
                onClose = onClose,
                modifier = modifier,
            )
        }

        else -> {
            val rules = remember(snapshot, pillId) { snapshot.rules.filter { it.pillId == pillId } }
            EditorForm(
                initial = PillDraft.from(pill, rules),
                saveKey = pillId,
                pillWrites = pillWrites,
                busy = busy,
                error = formError,
                adoptId = adoptId,
                onClose = onClose,
                modifier = modifier,
            )
        }
    }
}

@StringRes
internal fun WriteState.formErrorMessage(): Int? =
    when (val outcome = outcome) {
        is WriteOutcome.SavedNotArmed ->
            if (kind == WriteKind.SAVE) R.string.error_save_not_armed else null

        is WriteOutcome.Failed ->
            if (kind == WriteKind.SAVE) R.string.error_save else R.string.error_delete

        null, is WriteOutcome.Saved -> null
    }

internal fun WriteState.adoptPillId(): Long? =
    (outcome as? WriteOutcome.SavedNotArmed)?.takeIf { kind == WriteKind.SAVE }?.pillId

internal fun WriteState.isDeleteUnarmed(): Boolean = outcome is WriteOutcome.SavedNotArmed && kind == WriteKind.DELETE

internal fun WriteState.closesEditor(): Boolean = outcome is WriteOutcome.Saved

@Composable
private fun EditorForm(
    initial: PillDraft,
    saveKey: Long?,
    pillWrites: PillWriteController,
    busy: Boolean,
    error: String?,
    adoptId: Long?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by rememberSaveable(saveKey, stateSaver = PillDraftSaver) { mutableStateOf(initial) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var timePickerIndex by rememberSaveable { mutableIntStateOf(-1) }
    var daysIndex by rememberSaveable { mutableIntStateOf(-1) }
    var datesIndex by rememberSaveable { mutableIntStateOf(-1) }
    var showDelete by rememberSaveable { mutableStateOf(false) }
    var deleteHistory by rememberSaveable { mutableStateOf(false) }
    val errors = if (attempted) draft.errors() else emptySet()
    val isNew = draft.id == 0L
    val initialRuleIds =
        remember(saveKey) {
            initial.rules
                .map { it.id }
                .filter { it != 0L }
                .toSet()
        }
    val timeFormat = rememberTimeFormat()
    val activeLabel = stringResource(R.string.field_active)

    LaunchedEffect(adoptId) {
        if (adoptId != null && draft.id == 0L) {
            draft = draft.copy(id = adoptId)
        }
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text =
                    stringResource(
                        if (isNew) R.string.editor_new_title else R.string.editor_edit_title,
                    ),
                style = MaterialTheme.typography.headlineSmall,
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { heading() },
            )
            TextButton(onClick = onClose, enabled = !busy) {
                Text(stringResource(R.string.action_cancel))
            }
        }

        OutlinedTextField(
            value = draft.name,
            onValueChange = { draft = draft.copy(name = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_name)) },
            singleLine = true,
            enabled = !busy,
            isError = PillDraftError.NAME in errors || PillDraftError.NAME_TOO_LONG in errors,
            supportingText =
                errorText(
                    show = PillDraftError.NAME in errors || PillDraftError.NAME_TOO_LONG in errors,
                    message =
                        if (PillDraftError.NAME in errors) {
                            R.string.error_name
                        } else {
                            R.string.error_name_too_long
                        },
                ),
        )
        OutlinedTextField(
            value = draft.strength,
            onValueChange = { draft = draft.copy(strength = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_strength)) },
            singleLine = true,
            enabled = !busy,
        )
        OutlinedTextField(
            value = draft.notes,
            onValueChange = { draft = draft.copy(notes = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_notes)) },
            minLines = 2,
            maxLines = 4,
            enabled = !busy,
        )
        OutlinedTextField(
            value = draft.units,
            onValueChange = { draft = draft.copy(units = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_units)) },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = PillDraftError.UNITS in errors,
            supportingText = errorText(PillDraftError.UNITS in errors, R.string.error_units),
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(activeLabel, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.field_active_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = draft.active,
                onCheckedChange = { draft = draft.copy(active = it) },
                enabled = !busy,
                modifier = Modifier.semantics { contentDescription = activeLabel },
            )
        }

        RingPresentationSection(
            ringStyle = draft.ringStyle,
            soundPath = draft.soundPath,
            enabled = !busy,
            onRingStyleChange = { draft = draft.copy(ringStyle = it) },
            onSoundPathChange = { draft = draft.copy(soundPath = it) },
        )

        Text(
            text = stringResource(R.string.reminders_title),
            style = MaterialTheme.typography.titleMedium,
        )
        draft.rules.forEachIndexed { index, rule ->
            ReminderCard(
                rule = rule,
                timeFormat = timeFormat,
                enabled = !busy,
                onTimeClick = { timePickerIndex = index },
                onEnabledChange = { checked ->
                    draft = draft.withRules(draft.rules.replaceAt(index) { it.copy(enabled = checked) })
                },
                onRemove = {
                    draft = draft.withRules(draft.rules.filterIndexed { i, _ -> i != index })
                },
                onDaysClick = { daysIndex = index },
                onDatesClick = { datesIndex = index },
            )
        }
        if (PillDraftError.NO_REMINDERS in errors) {
            Text(
                text = stringResource(R.string.error_no_reminders),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OutlinedButton(
            onClick = {
                val nextTime =
                    draft.rules
                        .lastOrNull()
                        ?.defaultTime
                        ?.plusHours(1) ?: LocalTime.of(8, 0)
                draft = draft.withRules(draft.rules + AlarmRule(defaultTime = nextTime))
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.reminder_add))
        }

        error?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = {
                attempted = true
                if (draft.errors().isNotEmpty()) return@Button
                val removed = initialRuleIds - draft.rules.map { it.id }.toSet()
                pillWrites.save(draft.toEdit(removedRuleIds = removed))
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        ) {
            Text(stringResource(if (busy) R.string.action_saving else R.string.action_save))
        }
        if (!isNew) {
            val deleteLabel = stringResource(R.string.pill_delete_label, draft.name)
            OutlinedButton(
                onClick = { showDelete = true },
                modifier =
                    Modifier.fillMaxWidth().semantics {
                        contentDescription = deleteLabel
                    },
                enabled = !busy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    showDelete = false
                    deleteHistory = false
                }
            },
            title = { Text(stringResource(R.string.pill_delete_title, draft.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pill_delete_body))
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = deleteHistory,
                                    enabled = !busy,
                                    role = Role.Checkbox,
                                    onValueChange = { deleteHistory = it },
                                ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deleteHistory,
                            onCheckedChange = null,
                            enabled = !busy,
                        )
                        Text(
                            text = stringResource(R.string.pill_delete_history),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    if (deleteHistory) {
                        Text(
                            text = stringResource(R.string.pill_delete_history_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        pillWrites.delete(draft.id, deleteHistory)
                    },
                    enabled = !busy,
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDelete = false
                        deleteHistory = false
                    },
                    enabled = !busy,
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    val editedRule = draft.rules.getOrNull(timePickerIndex)
    if (editedRule != null) {
        TimePickerDialog(
            initial = editedRule.defaultTime,
            onConfirm = { time ->
                draft =
                    draft.withRules(
                        draft.rules.replaceAt(timePickerIndex) {
                            it.copy(defaultTime = time, overrides = normalizedOverrides(time, it.overrides))
                        },
                    )
            },
            onDismiss = { timePickerIndex = -1 },
        )
    }

    val daysRule = draft.rules.getOrNull(daysIndex)
    if (daysRule != null) {
        WeekdayTimesDialog(
            rule = daysRule,
            enabled = !busy,
            onOverridesChange = { overrides ->
                draft = draft.withRules(draft.rules.replaceAt(daysIndex) { it.copy(overrides = overrides) })
            },
            onDismiss = { daysIndex = -1 },
        )
    }

    val datesRule = draft.rules.getOrNull(datesIndex)
    if (datesRule != null) {
        CourseDatesDialog(
            rule = datesRule,
            enabled = !busy,
            onWindowChange = { window ->
                draft =
                    draft.withRules(
                        draft.rules.replaceAt(datesIndex) {
                            it.copy(startDate = window.start, endDate = window.end)
                        },
                    )
            },
            onDismiss = { datesIndex = -1 },
        )
    }
}

@Composable
private fun ReminderCard(
    rule: AlarmRule,
    timeFormat: TimeFormat,
    enabled: Boolean,
    onTimeClick: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onDaysClick: () -> Unit,
    onDatesClick: () -> Unit,
) {
    val time = timeFormat.format(rule.defaultTime)
    val reminderLabel = stringResource(R.string.reminder_enabled_label, time)
    val removeLabel = stringResource(R.string.reminder_remove_label, time)
    val daysLabel = stringResource(R.string.reminder_weekday_label, time)
    val datesLabel = stringResource(R.string.reminder_dates_label, time)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onTimeClick,
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.reminder_time_value, time))
                }
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = reminderLabel },
                )
                TextButton(
                    onClick = onRemove,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = removeLabel },
                ) {
                    Text(stringResource(R.string.action_remove))
                }
            }
            Text(
                text = summaryText(rule, timeFormat),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!rule.courseWindow.isValid) {
                Text(
                    text = stringResource(R.string.error_date_window),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row {
                TextButton(
                    onClick = onDaysClick,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = daysLabel },
                ) {
                    Text(stringResource(R.string.weekday_times_title))
                }
                TextButton(
                    onClick = onDatesClick,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = datesLabel },
                ) {
                    Text(stringResource(R.string.course_dates_title))
                }
            }
        }
    }
}

@Composable
private fun summaryText(
    rule: AlarmRule,
    timeFormat: TimeFormat,
): String {
    val summary = reminderSummary(rule)
    val base = stringResource(R.string.reminder_every_day_at, timeFormat.format(summary.defaultTime))
    val overrides =
        summary.overrides
            .joinToString(", ") { (day, time) -> "${formatDay(day)} ${timeFormat.format(time)}" }
    val days = if (overrides.isEmpty()) base else "$base · $overrides"
    val window = summary.window
    val start = window.start
    val end = window.end
    val windowText =
        when {
            start != null && end != null ->
                stringResource(R.string.reminder_window_between, formatDate(start), formatDate(end))

            start != null -> stringResource(R.string.reminder_window_from, formatDate(start))
            end != null -> stringResource(R.string.reminder_window_until, formatDate(end))
            else -> null
        }
    return if (windowText == null) days else "$days · $windowText"
}

@Composable
private fun EditorMessage(
    message: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message)
        TextButton(onClick = onClose) {
            Text(stringResource(R.string.action_back))
        }
    }
}

@Composable
private fun errorText(
    show: Boolean,
    message: Int,
): (@Composable () -> Unit)? =
    if (show) {
        { Text(stringResource(message)) }
    } else {
        null
    }

private fun <T> List<T>.replaceAt(
    index: Int,
    transform: (T) -> T,
): List<T> = mapIndexed { i, item -> if (i == index) transform(item) else item }
