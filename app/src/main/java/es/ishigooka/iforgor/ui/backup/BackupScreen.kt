package es.ishigooka.iforgor.ui.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.backup.BackupController
import es.ishigooka.iforgor.backup.BackupState
import es.ishigooka.iforgor.domain.BackupError

/**
 * Explicit JSON backup/restore.
 *
 * The document is chosen through SAF. Export writes the restorable database
 * subset and settings; import first validates the file, then asks for
 * confirmation (the destructive part is the controller's confirmImport call),
 * and only then runs the app-scoped transaction and alarm reconcile.
 */
@Composable
fun BackupScreen(
    controller: BackupController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liveState by controller.state.collectAsState()
    val state = liveState
    val busy = state.busy
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri?.let(controller::exportTo)
        }
    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(controller::prepareImport)
        }
    val exportLabel =
        stringResource(
            if (state is BackupState.Exporting) R.string.backup_exporting else R.string.backup_export_action,
        )
    val importLabel =
        stringResource(
            when (state) {
                is BackupState.Checking -> R.string.backup_checking
                is BackupState.Importing -> R.string.backup_importing

                BackupState.Idle,
                is BackupState.Exporting,
                is BackupState.Exported,
                is BackupState.ExportFailed,
                is BackupState.NeedsConfirmation,
                BackupState.Imported,
                BackupState.ImportedNotArmed,
                is BackupState.ImportFailed,
                -> R.string.backup_import_action
            },
        )
    val status = backupStatusText(state)
    val statusError =
        state is BackupState.ExportFailed ||
            state is BackupState.ImportFailed ||
            state is BackupState.ImportedNotArmed ||
            (state is BackupState.Exported && state.skippedRows > 0)
    val statusColor =
        if (statusError) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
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
                text = stringResource(R.string.backup_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { heading() },
            )
            TextButton(onClick = onClose, enabled = !busy) {
                Text(stringResource(R.string.action_back))
            }
        }
        Text(
            text = stringResource(R.string.backup_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        BackupSection(
            title = stringResource(R.string.backup_export_title),
            body = stringResource(R.string.backup_export_body),
        ) {
            Button(
                onClick = { exportLauncher.launch(EXPORT_FILE_NAME) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            ) {
                Text(exportLabel)
            }
        }

        BackupSection(
            title = stringResource(R.string.backup_import_title),
            body = stringResource(R.string.backup_import_body),
        ) {
            Button(
                onClick = { importLauncher.launch(IMPORT_MIME_TYPES) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            ) {
                Text(importLabel)
            }
        }

        status?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = statusColor,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }

    if (state is BackupState.NeedsConfirmation) {
        AlertDialog(
            onDismissRequest = controller::cancelPreparedImport,
            title = { Text(stringResource(R.string.backup_confirm_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.sourceName?.let { name ->
                        Text(stringResource(R.string.backup_confirm_source, name))
                    }
                    Text(stringResource(R.string.backup_confirm_body))
                }
            },
            confirmButton = {
                TextButton(onClick = controller::confirmImport) {
                    Text(stringResource(R.string.backup_confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = controller::cancelPreparedImport) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun BackupSection(
    title: String,
    body: String,
    action: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        action()
    }
}

@Composable
private fun backupStatusText(state: BackupState): String? =
    when (state) {
        BackupState.Exporting -> stringResource(R.string.backup_exporting)
        is BackupState.Exported ->
            if (state.skippedRows > 0) {
                pluralStringResource(
                    R.plurals.backup_exported_skipped,
                    state.skippedRows,
                    state.skippedRows,
                )
            } else {
                stringResource(R.string.backup_exported)
            }

        is BackupState.ExportFailed ->
            stringResource(
                when (state.problem) {
                    BackupError.TOO_LARGE -> R.string.backup_export_too_large
                    BackupError.INVALID_DATA -> R.string.backup_export_invalid

                    null,
                    BackupError.READ_FAILED,
                    BackupError.WRITE_FAILED,
                    BackupError.INVALID_FORMAT,
                    BackupError.INVALID_VERSION,
                    BackupError.OLDER_VERSION,
                    BackupError.NEWER_VERSION,
                    -> R.string.backup_export_failed
                },
            )

        BackupState.Checking -> stringResource(R.string.backup_checking)
        BackupState.Importing -> stringResource(R.string.backup_importing)
        BackupState.Imported -> stringResource(R.string.backup_imported)
        BackupState.ImportedNotArmed -> stringResource(R.string.backup_imported_not_armed)
        is BackupState.ImportFailed -> stringResource(importFailureText(state))
        BackupState.Idle, is BackupState.NeedsConfirmation -> null
    }

private fun importFailureText(state: BackupState.ImportFailed): Int =
    when (state.problem) {
        BackupError.TOO_LARGE -> R.string.backup_import_too_large
        BackupError.OLDER_VERSION -> R.string.backup_import_older
        BackupError.NEWER_VERSION -> R.string.backup_import_newer
        BackupError.INVALID_FORMAT,
        BackupError.INVALID_VERSION,
        BackupError.INVALID_DATA,
        -> R.string.backup_import_invalid

        BackupError.READ_FAILED -> R.string.backup_import_unreadable
        BackupError.WRITE_FAILED -> R.string.backup_import_failed
        null ->
            when (state.settingsRestored) {
                false -> R.string.backup_import_failed_settings
                true -> R.string.backup_import_failed
                null -> R.string.backup_import_failed_unknown
            }
    }

private const val EXPORT_FILE_NAME = "i-forgor-backup.json"

private val IMPORT_MIME_TYPES = arrayOf("application/json", "text/plain")
