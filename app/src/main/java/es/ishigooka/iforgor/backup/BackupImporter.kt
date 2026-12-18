package es.ishigooka.iforgor.backup

import es.ishigooka.iforgor.data.BackupData

/** The result of a confirmed import. */
sealed interface BackupImportOutcome {
    /** Data and settings were replaced and alarms were reconciled. */
    data object Imported : BackupImportOutcome

    /** Data and settings were replaced, but the alarm reconcile failed. */
    data object ImportedNotArmed : BackupImportOutcome

    /**
     * The database was not replaced. [settingsRestored] is false when the
     * previous preferences could not be put back, so the UI must not claim that
     * nothing changed.
     */
    data class Failed(
        val settingsRestored: Boolean,
    ) : BackupImportOutcome
}

/**
 * The write surface for a confirmed import.
 *
 * [es.ishigooka.iforgor.alarm.AlarmRuntime] is the implementation: once the
 * user has confirmed, the import holds the runtime entry lock and is not
 * cancellable part-way through its database transaction.
 */
fun interface BackupImporter {
    suspend fun importBackup(backup: BackupData): BackupImportOutcome
}
