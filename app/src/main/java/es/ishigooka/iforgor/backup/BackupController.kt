package es.ishigooka.iforgor.backup

import android.net.Uri
import android.util.Log
import es.ishigooka.iforgor.data.BackupCodec
import es.ishigooka.iforgor.data.BackupData
import es.ishigooka.iforgor.data.BackupException
import es.ishigooka.iforgor.data.BackupStore
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.BackupError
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

    data class Exported(
        /** Source rows left out because they were unreadable or not restorable. */
        val skippedRows: Int = 0,
    ) : BackupState

    data class ExportFailed(
        val problem: BackupError? = null,
    ) : BackupState

    data object Checking : BackupState {
        override val busy: Boolean get() = true
    }

    /** A parsed, validated file waiting for the user's destructive-action confirmation. */
    data class NeedsConfirmation(
        val backup: BackupData,
        val sourceName: String?,
    ) : BackupState {
        override val busy: Boolean get() = true
    }

    data object Importing : BackupState {
        override val busy: Boolean get() = true
    }

    data object Imported : BackupState

    data object ImportedNotArmed : BackupState

    /**
     * [settingsRestored] is null when the importer failed outside its outcome
     * contract and the app cannot promise what changed.
     */
    data class ImportFailed(
        val problem: BackupError? = null,
        val settingsRestored: Boolean? = true,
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
                    val read = store.readBackup()
                    val text = BackupCodec.encode(BackupData(read.database, currentSettings()))
                    files.write(uri, text)
                    BackupState.Exported(skippedRows = read.skippedRows)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: BackupException) {
                    Log.e(TAG, "backup export failed (${error.error})")
                    BackupState.ExportFailed(error.error)
                } catch (error: Throwable) {
                    Log.e(TAG, "backup export failed (${error.javaClass.simpleName})")
                    BackupState.ExportFailed()
                }
        }
    }

    fun prepareImport(uri: Uri) {
        if (_state.value.busy) return
        _state.value = BackupState.Checking
        scope.launch {
            _state.value =
                try {
                    val file = files.read(uri)
                    BackupState.NeedsConfirmation(
                        backup = BackupCodec.decode(file.text),
                        sourceName = file.name,
                    )
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: BackupException) {
                    Log.e(TAG, "backup import rejected (${error.error})")
                    BackupState.ImportFailed(problem = error.error)
                } catch (error: Throwable) {
                    Log.e(TAG, "backup import read failed (${error.javaClass.simpleName})")
                    BackupState.ImportFailed(problem = BackupError.READ_FAILED)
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
                        BackupImportOutcome.ImportedNotArmed -> BackupState.ImportedNotArmed
                        is BackupImportOutcome.Failed ->
                            BackupState.ImportFailed(settingsRestored = outcome.settingsRestored)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    Log.e(TAG, "backup import failed (${error.javaClass.simpleName})")
                    BackupState.ImportFailed(settingsRestored = null)
                }
        }
    }

    /** Discards the parsed file without touching local data. */
    fun cancelPreparedImport() {
        if (_state.value is BackupState.NeedsConfirmation) _state.value = BackupState.Idle
    }

    /**
     * Drops a finished outcome once a screen has shown it. A parsed-but-not-yet
     * confirmed file is also dropped: reopening the screen must ask for a fresh
     * file choice rather than replay an old confirmation.
     */
    fun consume() {
        if (_state.value.inFlight) return
        _state.value = BackupState.Idle
    }
}

private val BackupState.inFlight: Boolean
    get() =
        this is BackupState.Exporting ||
            this is BackupState.Checking ||
            this is BackupState.Importing

private const val TAG = "BackupController"
