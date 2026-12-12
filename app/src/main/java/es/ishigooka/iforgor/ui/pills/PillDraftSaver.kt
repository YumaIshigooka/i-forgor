package es.ishigooka.iforgor.ui.pills

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Keeps an in-progress edit across rotation and process death.
 *
 * The reminders are encoded as text because a draft mixes nullable ids, times,
 * per-day overrides and dates; the encoding is pure and unit-tested.
 */
val PillDraftSaver: Saver<PillDraft, Any> =
    listSaver(
        save = { draft ->
            listOf(
                draft.id,
                draft.name,
                draft.strength,
                draft.notes,
                draft.units,
                draft.active,
                encodeReminders(draft.reminders),
            )
        },
        restore = { saved ->
            PillDraft(
                id = saved[0] as Long,
                name = saved[1] as String,
                strength = saved[2] as String,
                notes = saved[3] as String,
                units = saved[4] as String,
                active = saved[5] as Boolean,
                reminders = decodeReminders(saved[6] as String),
            )
        },
    )

internal fun encodeReminders(reminders: List<ReminderDraft>): String =
    reminders.joinToString(LINE_SEPARATOR) { reminder ->
        listOf(
            reminder.id.toString(),
            reminder.time.toString(),
            if (reminder.enabled) "1" else "0",
            reminder.overrides.entries
                .sortedBy { it.key.value }
                .joinToString(OVERRIDE_SEPARATOR) { (day, time) -> "${day.name}=$time" },
            reminder.startDate?.toString().orEmpty(),
            reminder.endDate?.toString().orEmpty(),
        ).joinToString(FIELD_SEPARATOR)
    }

internal fun decodeReminders(encoded: String): List<ReminderDraft> {
    if (encoded.isEmpty()) return emptyList()
    return encoded.split(LINE_SEPARATOR).map { line ->
        val fields = line.split(FIELD_SEPARATOR)
        ReminderDraft(
            id = fields[0].toLong(),
            time = LocalTime.parse(fields[1]),
            enabled = fields[2] == "1",
            overrides = decodeOverrides(fields[3]),
            startDate = fields[4].ifEmpty { null }?.let(LocalDate::parse),
            endDate = fields[5].ifEmpty { null }?.let(LocalDate::parse),
        )
    }
}

private fun decodeOverrides(encoded: String): Map<DayOfWeek, LocalTime> {
    if (encoded.isEmpty()) return emptyMap()
    return encoded.split(OVERRIDE_SEPARATOR).associate { entry ->
        val (day, time) = entry.split("=", limit = 2)
        DayOfWeek.valueOf(day) to LocalTime.parse(time)
    }
}

private const val LINE_SEPARATOR = "\n"
private const val FIELD_SEPARATOR = ";"
private const val OVERRIDE_SEPARATOR = ","
