package es.ishigooka.iforgor.backup

import es.ishigooka.iforgor.data.BackupData

/** The result of a confirmed import. */
sealed interface BackupImportOutcome {
    /** Data and settings were replaced and alarms were reconciled. */
    data object Imported : BackupImportOutcome

    /** Data and settings were replaced, but the alarm reconcile failed. */
    data class ImportedNotArmed(
        val cause: Throwable,
    ) : BackupImportOutcome

    /** Nothing was replaced. */
    data class Failed(
        val cause: Throwable,
    ) : BackupImportOutcome
}

/**
 * The write surface for a confirmed import.
 *
 * [es.ishigooka.iforgor.alarm.AlarmRuntime] is the implementation: it owns the
 * entry mutex, the replace transaction, the settings update and the re-arm.
 */
fun interface BackupImporter {
    suspend fun importBackup(backup: BackupData): BackupImportOutcome
}
