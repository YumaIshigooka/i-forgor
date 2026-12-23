package es.ishigooka.iforgor.data

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * One pill plus the storage-only creation time the list is ordered by.
 *
 * Ids and creation time are preserved so a restore keeps the same ordering and
 * references. Custom ring sounds are device-local URI grants and are not part
 * of the backup; `Pill.soundPath` is always null in a restorable backup.
 */
data class BackupPill(
    val pill: Pill,
    val createdAt: Instant,
)

/**
 * The database part of a backup: every readable pill, alarm rule, override and
 * dose row, including terminal doses outside the snapshot window.
 *
 * Construction is also the validated restore envelope: a [BackupDatabase] can
 * only exist if the scheduler, notification ids, ring service and UI can accept
 * every value it carries. Terminal doses may outlive their rule or pill; an
 * archived pill name additionally requires the pill row to be gone. The codec
 * wraps this in a typed error for imported files; local export filters invalid
 * rows and reports the skipped count.
 */
data class BackupDatabase(
    val pills: List<BackupPill> = emptyList(),
    val rules: List<AlarmRule> = emptyList(),
    val doses: List<Dose> = emptyList(),
) {
    init {
        val pillIds = pills.map { it.pill.id }
        require(pillIds.all { it in BackupLimits.ID_RANGE }) {
            "pill ids must be in ${BackupLimits.ID_RANGE}"
        }
        require(pillIds.distinct().size == pillIds.size) { "duplicate pill ids" }
        require(pills.all { it.isRestorable() }) {
            "a pill is outside the restorable envelope"
        }

        val ruleIds = rules.map { it.id }
        require(ruleIds.all { it in BackupLimits.ID_RANGE }) {
            "rule ids must be in ${BackupLimits.ID_RANGE}"
        }
        require(ruleIds.distinct().size == ruleIds.size) { "duplicate rule ids" }
        val knownPills = pillIds.toSet()
        require(rules.all { it.isRestorable(knownPills) }) {
            "a rule is outside the restorable envelope"
        }

        val doseIds = doses.map { it.id }
        require(doseIds.all { it in BackupLimits.ID_RANGE }) {
            "dose ids must be in ${BackupLimits.ID_RANGE}"
        }
        require(doseIds.distinct().size == doseIds.size) { "duplicate dose ids" }
        val ruleDates = doses.map { it.ruleId to it.localDate }
        require(ruleDates.distinct().size == ruleDates.size) {
            "duplicate dose for one rule and local date"
        }
        require(doses.all { it.archivedPillName == null || it.pillId !in knownPills }) {
            "an archived pill name must describe a deleted pill"
        }
        val ruleOwners = rules.associate { it.id to it.pillId }
        require(doses.all { it.isRestorable(ruleOwners) }) {
            "a dose is outside the restorable envelope"
        }
    }
}

/** A complete backup file: database content plus the global alarm settings. */
data class BackupData(
    val database: BackupDatabase = BackupDatabase(),
    val settings: AlarmSettings = AlarmSettings(),
)

/**
 * The whole-table read plus how many source rows could not be represented.
 *
 * A nonzero [skippedRows] means the exported file is a faithful copy of the
 * restorable subset, not of every row in the database.
 */
data class BackupRead(
    val database: BackupDatabase,
    val skippedRows: Int = 0,
)

/** Limits and ranges the restore envelope validates. */
object BackupLimits {
    const val MAX_FILE_BYTES: Int = 16 * 1024 * 1024

    /** Keeps derived Int alarm/notification identities distinct and sequences sane. */
    const val MAX_ID: Long = 1_000_000_000L
    val ID_RANGE: LongRange = 1L..MAX_ID

    const val MAX_NAME_LENGTH: Int = Pill.MAX_NAME_LENGTH
    const val MAX_STRENGTH_LENGTH: Int = 512
    const val MAX_NOTES_LENGTH: Int = 16_384

    /**
     * The range the Material date picker offers. The wider instant range covers
     * the same local dates in any real zone.
     */
    val MIN_DATE: LocalDate = LocalDate.of(1900, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2100, 12, 31)
    val MIN_INSTANT: Instant = LocalDate.of(1899, 12, 31).atStartOfDay(ZoneOffset.UTC).toInstant()
    val MAX_INSTANT: Instant = LocalDate.of(2101, 1, 2).atStartOfDay(ZoneOffset.UTC).toInstant()
}

/** Why a backup could not be read, written, parsed or accepted. */
enum class BackupError {
    READ_FAILED,
    WRITE_FAILED,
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
 * has to survive an export, and it reports rows that could not be represented.
 * [replaceBackup] is one transaction, so a failed import leaves every previous
 * row intact.
 */
interface BackupStore {
    suspend fun readBackup(): BackupRead

    suspend fun replaceBackup(database: BackupDatabase)
}

internal fun BackupPill.isRestorable(): Boolean =
    pill.id in BackupLimits.ID_RANGE &&
        pill.name.length <= BackupLimits.MAX_NAME_LENGTH &&
        (pill.strength?.length ?: 0) <= BackupLimits.MAX_STRENGTH_LENGTH &&
        (pill.notes?.length ?: 0) <= BackupLimits.MAX_NOTES_LENGTH &&
        pill.soundPath == null &&
        createdAt in BackupLimits.MIN_INSTANT..BackupLimits.MAX_INSTANT &&
        createdAt.fitsEpochMillis()

internal fun AlarmRule.isRestorable(pillIds: Set<Long>): Boolean =
    id in BackupLimits.ID_RANGE &&
        pillId in pillIds &&
        startDate.isBackupDate() &&
        endDate.isBackupDate() &&
        (startDate == null || endDate == null || !endDate.isBefore(startDate))

internal fun Dose.isRestorable(ruleOwners: Map<Long, Long>): Boolean {
    val date = localDate
    val rule = ruleId
    val owner = ruleOwners[rule]
    return id in BackupLimits.ID_RANGE &&
        rule in BackupLimits.ID_RANGE &&
        pillId in BackupLimits.ID_RANGE &&
        date in BackupLimits.MIN_DATE..BackupLimits.MAX_DATE &&
        scheduledAt.isBackupInstant() &&
        actedAt?.isBackupInstant() != false &&
        snoozedUntil?.isBackupInstant() != false &&
        (archivedPillName?.length ?: 0) <= BackupLimits.MAX_NAME_LENGTH &&
        (status != DoseStatus.PENDING || owner != null) &&
        (owner == null || owner == pillId)
}

private fun LocalDate?.isBackupDate(): Boolean = this == null || this in BackupLimits.MIN_DATE..BackupLimits.MAX_DATE

private fun Instant.isBackupInstant(): Boolean =
    this in BackupLimits.MIN_INSTANT..BackupLimits.MAX_INSTANT && fitsEpochMillis()

private fun Instant.fitsEpochMillis(): Boolean = runCatching { toEpochMilli() }.isSuccess
