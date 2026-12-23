package es.ishigooka.iforgor.data

import android.database.sqlite.SQLiteDatabase
import es.ishigooka.iforgor.domain.Dose
import java.time.LocalDate

/**
 * The date-range history SQL, kept apart from [PillsRepository] so the
 * repository still owns the lock and read boundary.
 */
internal object HistoryRows {
    fun read(
        db: SQLiteDatabase,
        from: LocalDate,
        to: LocalDate,
    ): List<Dose> =
        db
            .rawQuery(
                "SELECT * FROM doses WHERE local_date BETWEEN ? AND ? ORDER BY scheduled_at, id",
                arrayOf(from.toString(), to.toString()),
            ).use { cursor -> cursor.readDoses() }
}
