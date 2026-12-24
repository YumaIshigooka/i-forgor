package es.ishigooka.iforgor.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.SettingsOutcome
import es.ishigooka.iforgor.alarm.SettingsWriteController
import es.ishigooka.iforgor.domain.AlarmSettings
import kotlin.math.roundToInt

/**
 * Global alarm timings, plus the entry point to explicit backup/restore.
 *
 * Every control is a slider bounded by [AlarmSettings]'s constants, so the
 * screen cannot produce an out-of-range value. Save goes through the
 * app-scoped [SettingsWriteController]: store write and reconcile are one
 * outcome, and the screen stays open on a failure. The backup entry point only
 * navigates; its confirmation and write live in the backup screen/controller.
 */
@Composable
fun SettingsScreen(
    initial: AlarmSettings,
    writes: SettingsWriteController,
    onClose: () -> Unit,
    onBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = SettingsDraft.from(initial)
    var grace by rememberSaveable { mutableIntStateOf(draft.graceMinutes) }
    var ringMinutes by rememberSaveable { mutableIntStateOf(draft.ringTimeoutMinutes) }
    var snooze by rememberSaveable { mutableIntStateOf(draft.defaultSnoozeMinutes) }
    var autoBase by rememberSaveable { mutableIntStateOf(draft.autoSnoozeBaseMinutes) }
    var autoMax by rememberSaveable { mutableIntStateOf(draft.autoSnoozeMax) }
    var widgetMax by rememberSaveable { mutableIntStateOf(draft.widgetMaxItems) }
    val writeState by writes.state.collectAsState()
    val outcome = writeState.outcome
    val busy = writeState.running
    val error =
        when (outcome) {
            null, SettingsOutcome.Saved -> null
            is SettingsOutcome.Failed -> stringResource(R.string.error_save)
            is SettingsOutcome.SavedNotArmed -> stringResource(R.string.error_save_not_armed)
        }

    LaunchedEffect(outcome) {
        if (outcome is SettingsOutcome.Saved) {
            writes.consume()
            onClose()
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
                text = stringResource(R.string.settings_title),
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

        SettingSlider(
            title = stringResource(R.string.settings_grace_title),
            body = stringResource(R.string.settings_grace_body),
            valueLabel = stringResource(R.string.settings_minutes, grace),
            value = grace,
            range = AlarmSettings.GRACE_MINUTES,
            onChange = { grace = it },
        )
        SettingSlider(
            title = stringResource(R.string.settings_ring_title),
            body = stringResource(R.string.settings_ring_body),
            valueLabel = stringResource(R.string.settings_minutes, ringMinutes),
            value = ringMinutes,
            range = AlarmSettings.RING_TIMEOUT_MINUTES,
            onChange = { ringMinutes = it },
        )
        SettingSlider(
            title = stringResource(R.string.settings_snooze_title),
            body = stringResource(R.string.settings_snooze_body),
            valueLabel = stringResource(R.string.settings_minutes, snooze),
            value = snooze,
            range = AlarmSettings.DEFAULT_SNOOZE_MINUTES,
            onChange = { snooze = it },
        )
        SettingSlider(
            title = stringResource(R.string.settings_auto_base_title),
            body = stringResource(R.string.settings_auto_base_body),
            valueLabel = stringResource(R.string.settings_minutes, autoBase),
            value = autoBase,
            range = AlarmSettings.AUTO_SNOOZE_BASE_MINUTES,
            onChange = { autoBase = it },
        )
        SettingSlider(
            title = stringResource(R.string.settings_auto_max_title),
            body = stringResource(R.string.settings_auto_max_body),
            valueLabel = pluralStringResource(R.plurals.settings_snoozes, autoMax, autoMax),
            value = autoMax,
            range = AlarmSettings.AUTO_SNOOZE_MAX,
            onChange = { autoMax = it },
        )
        SettingSlider(
            title = stringResource(R.string.settings_widget_max_title),
            body = stringResource(R.string.settings_widget_max_body),
            valueLabel = pluralStringResource(R.plurals.settings_widget_items, widgetMax, widgetMax),
            value = widgetMax,
            range = AlarmSettings.WIDGET_MAX_ITEMS,
            onChange = { widgetMax = it },
        )

        Text(
            text = stringResource(R.string.settings_backup_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.settings_backup_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onBackup, enabled = !busy) {
            Text(stringResource(R.string.settings_backup_action))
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
                writes.save(
                    SettingsDraft(
                        graceMinutes = grace,
                        ringTimeoutMinutes = ringMinutes,
                        defaultSnoozeMinutes = snooze,
                        autoSnoozeBaseMinutes = autoBase,
                        autoSnoozeMax = autoMax,
                        widgetMaxItems = widgetMax,
                    ).toSettings(),
                )
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        ) {
            Text(stringResource(if (busy) R.string.action_saving else R.string.action_save))
        }
    }
}

@Composable
private fun SettingSlider(
    title: String,
    body: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Text(text = valueLabel, style = MaterialTheme.typography.bodyLarge)
        }
        val steps = (range.last - range.first - 1).coerceAtLeast(0)
        val sliderState =
            rememberSliderState(
                value.toFloat(),
                steps,
                range.first.toFloat()..range.last.toFloat(),
            )
        // Keep the slider in step with the saved integer after rotation/restore.
        LaunchedEffect(value) {
            if (sliderState.value != value.toFloat()) sliderState.value = value.toFloat()
        }
        Slider(
            state = sliderState,
            onValueChange = { onChange(it.roundToInt()) },
            modifier =
                Modifier.semantics {
                    contentDescription = title
                    stateDescription = valueLabel
                },
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
