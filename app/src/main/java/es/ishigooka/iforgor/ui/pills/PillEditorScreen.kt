package es.ishigooka.iforgor.ui.pills

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.ScheduleEditor
import es.ishigooka.iforgor.data.PillsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Create or edit one pill.
 *
 * A new pill saves through [ScheduleEditor], so the write and the alarm
 * reconcile stay one seam (R8). All validation lives in [PillDraft]; this file
 * only renders it and forwards the result.
 */
@Composable
fun PillEditorScreen(
    pillId: Long?,
    repository: PillsRepository,
    scheduleEditor: ScheduleEditor,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by repository.snapshot.collectAsState()
    var loaded by remember(pillId) { mutableStateOf(false) }
    val pill = pillId?.let { id -> snapshot.pills.firstOrNull { it.id == id } }

    LaunchedEffect(pillId) {
        repository.refresh()
        loaded = true
    }

    when {
        pillId == null -> {
            EditorForm(
                initial = PillDraft.blank(),
                saveKey = null,
                scheduleEditor = scheduleEditor,
                onDone = onDone,
                onCancel = onCancel,
                modifier = modifier,
            )
        }

        !loaded -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        pill == null -> {
            EditorMessage(
                message = stringResource(R.string.editor_not_found),
                onBack = onCancel,
                modifier = modifier,
            )
        }

        else -> {
            val rules = remember(snapshot, pillId) { snapshot.rules.filter { it.pillId == pillId } }
            EditorForm(
                initial = PillDraft.from(pill, rules),
                saveKey = pillId,
                scheduleEditor = scheduleEditor,
                onDone = onDone,
                onCancel = onCancel,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun EditorForm(
    initial: PillDraft,
    saveKey: Long?,
    scheduleEditor: ScheduleEditor,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by rememberSaveable(saveKey, stateSaver = PillDraftSaver) { mutableStateOf(initial) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    var timePickerIndex by rememberSaveable { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    val errors = if (attempted) draft.errors() else emptySet()
    val isNew = draft.id == 0L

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
            TextButton(onClick = onCancel, enabled = !saving) {
                Text(stringResource(R.string.action_cancel))
            }
        }

        OutlinedTextField(
            value = draft.name,
            onValueChange = { draft = draft.copy(name = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_name)) },
            singleLine = true,
            isError = PillDraftError.NAME in errors,
            supportingText = errorText(PillDraftError.NAME in errors, R.string.error_name),
        )
        OutlinedTextField(
            value = draft.strength,
            onValueChange = { draft = draft.copy(strength = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_strength)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = draft.notes,
            onValueChange = { draft = draft.copy(notes = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_notes)) },
            minLines = 2,
            maxLines = 4,
        )
        OutlinedTextField(
            value = draft.units,
            onValueChange = { draft = draft.copy(units = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.field_units)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = PillDraftError.UNITS in errors,
            supportingText = errorText(PillDraftError.UNITS in errors, R.string.error_units),
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.field_active), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.field_active_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = draft.active,
                onCheckedChange = { draft = draft.copy(active = it) },
            )
        }

        Text(
            text = stringResource(R.string.reminders_title),
            style = MaterialTheme.typography.titleMedium,
        )
        draft.reminders.forEachIndexed { index, reminder ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { timePickerIndex = index },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(reminderTimeLabel(reminder.time))
                }
                Switch(
                    checked = reminder.enabled,
                    onCheckedChange = { checked ->
                        draft = draft.copy(reminders = draft.reminders.replaceAt(index) { it.copy(enabled = checked) })
                    },
                )
                TextButton(
                    onClick = { draft = draft.copy(reminders = draft.reminders.filterIndexed { i, _ -> i != index }) },
                ) {
                    Text(stringResource(R.string.action_remove))
                }
            }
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
                    draft.reminders
                        .lastOrNull()
                        ?.time
                        ?.plusHours(1) ?: LocalTime.of(8, 0)
                draft = draft.copy(reminders = draft.reminders + ReminderDraft(time = nextTime))
            },
            enabled = !saving,
        ) {
            Text(stringResource(R.string.reminder_add))
        }

        if (saveFailed) {
            Text(
                text = stringResource(R.string.error_save),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = {
                attempted = true
                if (draft.errors().isNotEmpty()) return@Button
                saving = true
                saveFailed = false
                scope.launch {
                    try {
                        scheduleEditor.savePill(draft.toPill(), draft.toRules(draft.id))
                        onDone()
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        saveFailed = true
                    } finally {
                        saving = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !saving,
        ) {
            Text(stringResource(if (saving) R.string.action_saving else R.string.action_save))
        }
    }

    val editedReminder = draft.reminders.getOrNull(timePickerIndex)
    if (editedReminder != null) {
        TimePickerDialog(
            initial = editedReminder.time,
            onConfirm = { time ->
                draft = draft.copy(reminders = draft.reminders.replaceAt(timePickerIndex) { it.copy(time = time) })
            },
            onDismiss = { timePickerIndex = -1 },
        )
    }
}

@Composable
private fun EditorMessage(
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message)
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.action_back))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialog(
    initial: LocalTime,
    onConfirm: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val state =
        rememberTimePickerState(
            initialHour = initial.hour,
            initialMinute = initial.minute,
            is24Hour = is24Hour,
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_time)) },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(LocalTime.of(state.hour, state.minute))
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.action_set))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun reminderTimeLabel(time: LocalTime): String {
    val formatter = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    return stringResource(R.string.reminder_time_value, formatter.format(time))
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
