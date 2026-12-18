package es.ishigooka.iforgor.backup

import android.net.Uri
import es.ishigooka.iforgor.data.BackupCodec
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.data.BackupError
import es.ishigooka.iforgor.data.BackupException
import es.ishigooka.iforgor.data.BackupLimits
import es.ishigooka.iforgor.data.BackupStore
import es.ishigooka.iforgor.domain.AlarmSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the app-scoped backup flow is doing. */
sealed interface BackupState {
    /** True while the screen must not start another file operation or leave. */
    val busy: Boolean get() = false

    data object Idle : BackupState

    data object Exporting : BackupState {
        override val busy: Boolean get() = true
    }

    data object Exported : BackupState

    data class ExportFailed(
        val cause: Throwable,
        val problem: BackupError? = null,
    ) : BackupState

    data object Checking : BackupState {
        override val busy: Boolean get() = true
    }

    /** A parsed, validated file waiting for the user's destructive-action confirmation. */
    data class NeedsConfirmation(
        val backup: BackupData,
    ) : BackupState {
        override val busy: Boolean get() = true
    }

    data object Importing : BackupState {
        override val busy: Boolean get() = true
    }

    data object Imported : BackupState

    data class ImportedNotArmed(
        val cause: Throwable,
    ) : BackupState

    data class ImportFailed(
        val problem: BackupError?,
        val cause: Throwable?,
    ) : BackupState
}

/**
 * Runs export and import in the application scope.
 *
 * A backup file is read and validated before the destructive confirmation is
 * shown, and [confirmImport] is the only method that calls the importer. The
 * write outlives the screen, so composition changes cannot interrupt it.
 */
class BackupController(
    private val store: BackupStore,
    private val currentSettings: () -> AlarmSettings,
    private val importer: BackupImporter,
    private val files: BackupFiles,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    fun exportTo(uri: Uri) {
        if (_state.value.busy) return
        _state.value = BackupState.Exporting
        scope.launch {
            _state.value =
                try {
                    val backup = BackupData(store.readBackup(), currentSettings())
                    val text = BackupCodec.encode(backup)
                    if (text.toByteArray(Charsets.UTF_8).size > BackupLimits.MAX_FILE_BYTES) {
                        throw BackupException(BackupError.TOO_LARGE)
                    }
                    files.write(uri, text)
                    BackupState.Exported
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: BackupException) {
                    BackupState.ExportFailed(error, error.error)
                } catch (error: Throwable) {
                    BackupState.ExportFailed(error)
                }
        }
    }

    fun prepareImport(uri: Uri) {
        if (_state.value.busy) return
        _state.value = BackupState.Checking
        scope.launch {
            _state.value =
                try {
                    BackupState.NeedsConfirmation(BackupCodec.decode(files.read(uri)))
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: BackupException) {
                    BackupState.ImportFailed(error.error, error)
                } catch (error: Throwable) {
                    BackupState.ImportFailed(BackupError.UNREADABLE, error)
                }
        }
    }

    fun confirmImport() {
        val pending = _state.value as? BackupState.NeedsConfirmation ?: return
        _state.value = BackupState.Importing
        scope.launch {
            _state.value =
                try {
                    when (val outcome = importer.importBackup(pending.backup)) {
                        BackupImportOutcome.Imported -> BackupState.Imported
                        is BackupImportOutcome.ImportedNotArmed ->
                            BackupState.ImportedNotArmed(outcome.cause)
                        is BackupImportOutcome.Failed -> BackupState.ImportFailed(null, outcome.cause)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    BackupState.ImportFailed(null, error)
                }
        }
    }

    /** Discards the parsed file without touching local data. */
    fun cancelPreparedImport() {
        if (_state.value is BackupState.NeedsConfirmation) _state.value = BackupState.Idle
    }

    /** Drops a finished outcome once a screen has shown it. */
    fun consume() {
        if (!_state.value.busy) _state.value = BackupState.Idle
    }
}
