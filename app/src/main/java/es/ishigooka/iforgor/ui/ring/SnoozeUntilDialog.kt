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
import androidx.compose.runtime.LaunchedEffect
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
import es.ishigooka.iforgor.domain.AlarmPolicy
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.common.LocalDatePickerDialog
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.rememberClockTick
import es.ishigooka.iforgor.ui.common.rememberTimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Resolves the picked local date and time in [zone]. */
fun snoozeTarget(
    date: LocalDate,
    time: LocalTime,
    zone: ZoneId,
): Instant = date.atTime(time).atZone(zone).toInstant()

/**
 * The "Snooze until…" picker: a date plus a time, with the R4 warning when the
 * chosen target crosses a later dose (R2, resolved by [AlarmPolicy]).
 *
 * The clock ticks while the dialog is open, so a target cannot silently become
 * past; a rejected runtime outcome is surfaced instead of closing the ring.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnoozeUntilDialog(
    initialTarget: Instant,
    pendingDoses: List<Dose>,
    rejected: Boolean,
    failed: Boolean = false,
    busy: Boolean,
    onTargetChanged: () -> Unit,
    onConfirm: (Instant) -> Unit,
    onDismiss: () -> Unit,
    appTime: AppTime = AppTime.Default,
) {
    val tick = rememberClockTick(appTime)
    val zone = tick.zone
    val now = tick.now
    val initial = remember(initialTarget, zone) { initialTarget.atZone(zone) }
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
    val crossing = AlarmPolicy.supersedingDose(pendingDoses, now, target)
    val timeFormat = rememberTimeFormat()

    LaunchedEffect(timeState.hour, timeState.minute, dateEpochDay) {
        onTargetChanged()
    }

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
                                timeFormat.format(crossing.dueAt.atZone(zone).toLocalTime()),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val error =
                    when {
                        rejected -> R.string.snooze_rejected
                        failed -> R.string.history_action_failed
                        !target.isAfter(now) -> R.string.snooze_target_past
                        else -> null
                    }
                if (error != null) {
                    Text(
                        text = stringResource(error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(target) },
                enabled = target.isAfter(now) && !busy,
            ) {
                Text(stringResource(R.string.action_snooze))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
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
