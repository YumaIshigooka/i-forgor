package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillEdit
import es.ishigooka.iforgor.data.PillsRepository
import kotlinx.coroutines.CancellationException

/** The alarm/schedule reconcile seam a schedule write calls after it commits. */
fun interface ScheduleReconciler {
    suspend fun onScheduleChanged()

    /**
     * Clears missed notifications for history rows that a delete removed, then
     * reconciles. The default keeps fakes and old callers focused on reconcile.
     */
    suspend fun onDoseHistoryDeleted(doseIds: LongArray) = onScheduleChanged()
}

/** The result of one committed-or-not schedule write. */
sealed interface WriteOutcome {
    data class Saved(
        val pillId: Long,
    ) : WriteOutcome

    /** The rows are committed, but the alarm pass failed; retrying the write is safe. */
    data class SavedNotArmed(
        val pillId: Long,
        val cause: Throwable,
    ) : WriteOutcome

    /** Nothing was committed. */
    data class Failed(
        val cause: Throwable,
    ) : WriteOutcome
}

/** The write surface a screen depends on; implemented by [ScheduleEditor]. */
interface ScheduleWriter {
    suspend fun savePill(edit: PillEdit): WriteOutcome

    suspend fun deletePill(
        pillId: Long,
        deleteHistory: Boolean = false,
    ): WriteOutcome
}

/**
 * Owns the write contract: intent in, outcome out.
 *
 * The caller must be app-scoped (see [PillWriteController]): a screen leaving
 * the composition cannot cancel the write between commit and reconcile, so a
 * saved pill cannot end up without its alarm pass.
 */
class ScheduleEditor(
    private val repository: PillsRepository,
    private val reconciler: ScheduleReconciler,
) : ScheduleWriter {
    override suspend fun savePill(edit: PillEdit): WriteOutcome =
        write {
            WriteCommit(pillId = repository.applyPillEdit(edit))
        }

    override suspend fun deletePill(
        pillId: Long,
        deleteHistory: Boolean,
    ): WriteOutcome =
        write {
            val removed = repository.deletePill(pillId, deleteHistory)
            WriteCommit(pillId = pillId, removedDoseIds = removed)
        }

    private suspend fun write(commit: suspend () -> WriteCommit): WriteOutcome {
        val committed =
            try {
                commit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                return WriteOutcome.Failed(error)
            }
        return try {
            if (committed.removedDoseIds.isEmpty()) {
                reconciler.onScheduleChanged()
            } else {
                reconciler.onDoseHistoryDeleted(committed.removedDoseIds.toLongArray())
            }
            WriteOutcome.Saved(committed.pillId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            WriteOutcome.SavedNotArmed(committed.pillId, error)
        }
    }

    private data class WriteCommit(
        val pillId: Long,
        val removedDoseIds: List<Long> = emptyList(),
    )
}
