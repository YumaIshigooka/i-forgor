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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.AlarmSettings
import kotlin.math.roundToInt

/**
 * Global alarm timings.
 *
 * Every control is a slider bounded by [AlarmSettings]'s constants, so the
 * screen cannot produce an out-of-range value; Save hands one fully valid
 * [AlarmSettings] to the caller, which persists it and reconciles alarms once.
 */
@Composable
fun SettingsScreen(
    initial: AlarmSettings,
    onSave: (AlarmSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = SettingsDraft.from(initial)
    var grace by rememberSaveable { mutableIntStateOf(draft.graceMinutes) }
    var ringMinutes by rememberSaveable { mutableIntStateOf(draft.ringTimeoutMinutes) }
    var snooze by rememberSaveable { mutableIntStateOf(draft.defaultSnoozeMinutes) }
    var autoBase by rememberSaveable { mutableIntStateOf(draft.autoSnoozeBaseMinutes) }
    var autoMax by rememberSaveable { mutableIntStateOf(draft.autoSnoozeMax) }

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
            TextButton(onClick = onClose) {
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
            range = AlarmSettings.RING_TIMEOUT_SECONDS.first / 60..AlarmSettings.RING_TIMEOUT_SECONDS.last / 60,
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
            valueLabel = stringResource(R.string.settings_count, autoMax),
            value = autoMax,
            range = AlarmSettings.AUTO_SNOOZE_MAX,
            onChange = { autoMax = it },
        )

        Button(
            onClick = {
                onSave(
                    SettingsDraft(
                        graceMinutes = grace,
                        ringTimeoutMinutes = ringMinutes,
                        defaultSnoozeMinutes = snooze,
                        autoSnoozeBaseMinutes = autoBase,
                        autoSnoozeMax = autoMax,
                    ).toSettings(),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.action_save))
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
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.semantics { contentDescription = title },
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
