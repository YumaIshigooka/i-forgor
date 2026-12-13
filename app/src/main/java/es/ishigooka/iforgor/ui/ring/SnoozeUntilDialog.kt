package es.ishigooka.iforgor.ui.ring

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.ui.pills.LocalDatePickerDialog
import es.ishigooka.iforgor.ui.pills.formatDate
import es.ishigooka.iforgor.ui.pills.rememberTimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The "Snooze until…" picker: a date plus a time, with the R4 warning when the
 * chosen target crosses a later dose. A target that is not in the future is
 * shown as an error and cannot be confirmed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnoozeUntilDialog(
    now: Instant,
    initialTarget: Instant,
    upcoming: List<Dose>,
    onConfirm: (Instant) -> Unit,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initial = initialTarget.atZone(zone)
    var dateEpochDay by rememberSaveable { mutableLongStateOf(initial.toLocalDate().toEpochDay()) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val timeState =
        rememberTimePickerState(
            initialHour = initial.hour,
            initialMinute = initial.minute,
            is24Hour = is24Hour,
        )
    val date = LocalDate.ofEpochDay(dateEpochDay)
    val time = LocalTime.of(timeState.hour, timeState.minute)
    val target = snoozeTarget(date, time, zone)
    val crossing = crossingDose(upcoming, now, target)
    val timeFormat = rememberTimeFormat()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.snooze_until_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { pickingDate = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(formatDate(date))
                }
                TimePicker(state = timeState)
                if (crossing != null) {
                    Text(
                        text =
                            stringResource(
                                R.string.snooze_crosses,
                                timeFormat.format(crossing.scheduledAt.atZone(zone).toLocalTime()),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!target.isAfter(now)) {
                    Text(
                        text = stringResource(R.string.snooze_target_past),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(target) },
                enabled = target.isAfter(now),
            ) {
                Text(stringResource(R.string.action_snooze))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )

    if (pickingDate) {
        LocalDatePickerDialog(
            initial = date,
            onConfirm = { picked ->
                dateEpochDay = picked.toEpochDay()
                pickingDate = false
            },
            onDismiss = { pickingDate = false },
        )
    }
}
