package es.ishigooka.iforgor.ui.pills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.CourseWindow
import es.ishigooka.iforgor.domain.courseWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The optional inclusive course window for one reminder.
 *
 * Edits apply to the draft immediately (rotation-safe). An inverted window is
 * not silently corrected: the card and [PillDraft.errors] show the same
 * [CourseWindow.isValid] predicate, and saving is blocked until it is fixed.
 */
@Composable
internal fun CourseDatesDialog(
    rule: AlarmRule,
    enabled: Boolean,
    onWindowChange: (CourseWindow) -> Unit,
    onDismiss: () -> Unit,
) {
    var picker by rememberSaveable { mutableIntStateOf(-1) }
    val window = rule.courseWindow

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.course_dates_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DateRow(
                    label = stringResource(R.string.date_starts),
                    value = window.start,
                    clearLabel = stringResource(R.string.date_clear_start),
                    enabled = enabled,
                    onPick = { picker = 0 },
                    onClear = { onWindowChange(window.copy(start = null)) },
                )
                DateRow(
                    label = stringResource(R.string.date_ends),
                    value = window.end,
                    clearLabel = stringResource(R.string.date_clear_end),
                    enabled = enabled,
                    onPick = { picker = 1 },
                    onClear = { onWindowChange(window.copy(end = null)) },
                )
                if (!window.isValid) {
                    Text(
                        text = stringResource(R.string.error_date_window),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = enabled) {
                Text(stringResource(R.string.action_done))
            }
        },
    )

    when (picker) {
        0 ->
            LocalDatePickerDialog(
                initial = window.start,
                onConfirm = { onWindowChange(window.copy(start = it)) },
                onDismiss = { picker = -1 },
            )

        1 ->
            LocalDatePickerDialog(
                initial = window.end,
                onConfirm = { onWindowChange(window.copy(end = it)) },
                onDismiss = { picker = -1 },
            )
    }
}

@Composable
private fun DateRow(
    label: String,
    value: LocalDate?,
    clearLabel: String,
    enabled: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = onPick,
            modifier = Modifier.weight(1f),
            enabled = enabled,
        ) {
            Text(
                text =
                    stringResource(
                        R.string.date_value,
                        label,
                        value?.let(::formatDate) ?: stringResource(R.string.date_not_set),
                    ),
            )
        }
        TextButton(
            onClick = onClear,
            enabled = enabled && value != null,
            modifier = Modifier.semantics { contentDescription = clearLabel },
        ) {
            Text(stringResource(R.string.action_clear))
        }
    }
}

/** Material date picker with a `LocalDate` in/out and UTC-midnight conversion. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalDatePickerDialog(
    initial: LocalDate?,
    onConfirm: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis =
                initial
                    ?.atStartOfDay(ZoneOffset.UTC)
                    ?.toInstant()
                    ?.toEpochMilli(),
        )
    val selected = state.selectedDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    selected?.let { millis ->
                        onConfirm(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                },
                enabled = selected != null,
            ) {
                Text(stringResource(R.string.action_set))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        DatePicker(state = state)
    }
}
