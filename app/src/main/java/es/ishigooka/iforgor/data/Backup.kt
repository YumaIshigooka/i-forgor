package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import java.time.Instant

/**
 * One pill plus the storage-only creation time the list is ordered by.
 *
 * Backup/restore preserves every field, including ids and creation time, so a
 * restored installation looks and behaves exactly like the exported one.
 */
data class BackupPill(
    val pill: Pill,
    val createdAt: Instant,
)

/**
 * The database part of a backup: every readable pill, alarm rule, override and
 * dose row, including terminal doses outside the snapshot window.
 */
data class BackupDatabase(
    val pills: List<BackupPill> = emptyList(),
    val rules: List<AlarmRule> = emptyList(),
    val doses: List<Dose> = emptyList(),
) {
    init {
        val pillIds = pills.map { it.pill.id }
        require(pillIds.all { it > 0L }) { "pill ids must be positive" }
        require(pillIds.distinct().size == pillIds.size) { "duplicate pill ids" }
        require(pills.all { it.createdAt.fitsEpochMillis() }) {
            "a pill creation time is outside the storage range"
        }

        val ruleIds = rules.map { it.id }
        require(ruleIds.all { it > 0L }) { "rule ids must be positive" }
        require(ruleIds.distinct().size == ruleIds.size) { "duplicate rule ids" }
        val knownPills = pillIds.toSet()
        require(rules.all { it.pillId in knownPills }) {
            "a rule references a pill that is missing from the backup"
        }

        val doseIds = doses.map { it.id }
        require(doseIds.all { it > 0L }) { "dose ids must be positive" }
        require(doseIds.distinct().size == doseIds.size) { "duplicate dose ids" }
        require(doses.all { it.ruleId > 0L && it.pillId > 0L }) {
            "dose rule and pill ids must be positive"
        }
        val ruleDates = doses.map { it.ruleId to it.localDate }
        require(ruleDates.distinct().size == ruleDates.size) {
            "duplicate dose for one rule and local date"
        }
        require(
            doses.all { dose ->
                dose.scheduledAt.fitsEpochMillis() &&
                    dose.actedAt?.fitsEpochMillis() != false &&
                    dose.snoozedUntil?.fitsEpochMillis() != false
            },
        ) {
            "a dose time is outside the storage range"
        }
        val ruleOwners = rules.associate { it.id to it.pillId }
        require(
            doses.all { dose ->
                val owner = ruleOwners[dose.ruleId]
                owner == null || owner == dose.pillId
            },
        ) {
            "a dose references a rule that belongs to another pill"
        }
    }

    private fun Instant.fitsEpochMillis(): Boolean = runCatching { toEpochMilli() }.isSuccess
}

/** A complete backup file: database content plus the global alarm settings. */
data class BackupData(
    val database: BackupDatabase = BackupDatabase(),
    val settings: AlarmSettings = AlarmSettings(),
)

/** The size cap applied to backup files in both directions. */
object BackupLimits {
    const val MAX_FILE_BYTES: Int = 16 * 1024 * 1024
}

/** Why a backup could not be read, written, parsed or accepted. */
enum class BackupError {
    UNREADABLE,
    TOO_LARGE,
    INVALID_FORMAT,
    INVALID_VERSION,
    OLDER_VERSION,
    NEWER_VERSION,
    INVALID_DATA,
}

/** A typed backup failure. The UI maps [error] to a user-facing message. */
class BackupException(
    val error: BackupError,
    cause: Throwable? = null,
) : Exception(error.name, cause)

/**
 * The full-database read/replace seam used by backup/restore.
 *
 * [readBackup] is deliberately not the bounded snapshot: old terminal history
 * has to survive an export. [replaceBackup] is one transaction, so a failed
 * import leaves every previous row intact.
 */
interface BackupStore {
    suspend fun readBackup(): BackupDatabase

    suspend fun replaceBackup(database: BackupDatabase)
}
