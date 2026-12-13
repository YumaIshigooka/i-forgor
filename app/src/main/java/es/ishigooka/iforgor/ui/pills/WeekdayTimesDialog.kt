package es.ishigooka.iforgor.ui.pills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import es.ishigooka.iforgor.ui.common.formatDay
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Per-weekday custom times for one reminder.
 *
 * Edits apply to the draft immediately, so a rotation cannot discard them. A
 * custom time is stored only after the time picker confirms and only when it
 * differs from the default ([overrideAt]); a day is never "enabled" with the
 * default time.
 */
@Composable
internal fun WeekdayTimesDialog(
    rule: AlarmRule,
    enabled: Boolean,
    onOverridesChange: (Map<DayOfWeek, LocalTime>) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingDay by rememberSaveable { mutableIntStateOf(-1) }
    val timeFormat = rememberTimeFormat()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.weekday_times_title)) },
        text = {
            Column(
                modifier =
                    Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.weekday_times_body, timeFormat.format(rule.defaultTime)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (day in DayOfWeek.values()) {
                    val override = rule.overrides[day]
                    val switchLabel = stringResource(R.string.weekday_custom_label, formatDay(day))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatDay(day),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = override != null,
                            onCheckedChange = { on ->
                                if (on) {
                                    // Only the picker may add a custom time.
                                    editingDay = day.ordinal
                                } else {
                                    onOverridesChange(rule.overrides - day)
                                }
                            },
                            enabled = enabled,
                            modifier = Modifier.semantics { contentDescription = switchLabel },
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { editingDay = day.ordinal },
                            enabled = enabled && override != null,
                        ) {
                            Text(timeFormat.format(override ?: rule.defaultTime))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = enabled) {
                Text(stringResource(R.string.action_done))
            }
        },
    )

    if (editingDay in DayOfWeek.values().indices) {
        val day = DayOfWeek.values()[editingDay]
        TimePickerDialog(
            initial = rule.overrides[day] ?: rule.defaultTime,
            onConfirm = { time ->
                onOverridesChange(overrideAt(rule.defaultTime, rule.overrides, day, time))
            },
            onDismiss = { editingDay = -1 },
        )
    }
}
