package es.ishigooka.iforgor.ui.pills

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.RingStyle

/**
 * The per-pill presentation controls: an explicit ring style and an optional
 * custom sound.
 *
 * A picked sound is only accepted when the persistable read grant succeeds;
 * otherwise the row says so and the stored value is left alone. Old grants are
 * not released because another pill may reference the same URI.
 */
@Composable
fun RingPresentationSection(
    ringStyle: RingStyle,
    soundPath: String?,
    enabled: Boolean,
    onRingStyleChange: (RingStyle) -> Unit,
    onSoundPathChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    var grantFailed by remember { mutableStateOf(false) }
    val soundPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val persisted =
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }.isSuccess
                grantFailed = !persisted
                if (persisted) onSoundPathChange(uri.toString())
            }
        }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.ring_style_title),
            style = MaterialTheme.typography.titleMedium,
        )
        RingStyleOption(
            style = RingStyle.FULL_SCREEN,
            label = R.string.ring_style_full_screen,
            selected = ringStyle,
            enabled = enabled,
            onSelect = onRingStyleChange,
        )
        RingStyleOption(
            style = RingStyle.NOTIFICATION,
            label = R.string.ring_style_notification,
            selected = ringStyle,
            enabled = enabled,
            onSelect = onRingStyleChange,
        )

        Text(
            text = stringResource(R.string.ring_sound_title),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text =
                stringResource(
                    if (soundPath == null) R.string.ring_sound_default else R.string.ring_sound_custom,
                ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (grantFailed) {
            Text(
                text = stringResource(R.string.ring_sound_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { soundPicker.launch(arrayOf("audio/*")) },
                enabled = enabled,
            ) {
                Text(stringResource(R.string.ring_sound_choose))
            }
            if (soundPath != null) {
                TextButton(
                    onClick = { onSoundPathChange(null) },
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.ring_sound_clear))
                }
            }
        }
    }
}

@Composable
private fun RingStyleOption(
    style: RingStyle,
    label: Int,
    selected: RingStyle,
    enabled: Boolean,
    onSelect: (RingStyle) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected == style,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = { onSelect(style) },
                ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == style, onClick = null, enabled = enabled)
        Text(
            text = stringResource(label),
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
