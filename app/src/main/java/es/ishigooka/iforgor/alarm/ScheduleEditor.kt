package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.domain.PillEdit
import kotlinx.coroutines.CancellationException

/** The one alarm-reconcile entry a schedule write calls after it commits. */
fun interface ScheduleReconciler {
    suspend fun onScheduleChanged()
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
    override suspend fun savePill(edit: PillEdit): WriteOutcome = write { repository.applyPillEdit(edit) }

    override suspend fun deletePill(
        pillId: Long,
        deleteHistory: Boolean,
    ): WriteOutcome =
        write {
            repository.deletePill(pillId, deleteHistory)
            pillId
        }

    private suspend fun write(commit: suspend () -> Long): WriteOutcome {
        val pillId =
            try {
                commit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                return WriteOutcome.Failed(error)
            }
        return try {
            reconciler.onScheduleChanged()
            WriteOutcome.Saved(pillId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            WriteOutcome.SavedNotArmed(pillId, error)
        }
    }
}
