package es.ishigooka.iforgor.ui.pills

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.RingStyle
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * Keeps an in-progress edit across rotation and process death.
 *
 * The rules are encoded as text because a draft mixes nullable ids, times,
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
                encodeRules(draft.rules),
                draft.ringStyle?.name.orEmpty(),
                draft.soundPath.orEmpty(),
            )
        },
        restore = { saved ->
            val id = saved[0] as Long
            PillDraft(
                id = id,
                name = saved[1] as String,
                strength = saved[2] as String,
                notes = saved[3] as String,
                units = saved[4] as String,
                active = saved[5] as Boolean,
                rules = decodeRules(saved[6] as String).map { it.copy(pillId = id) },
                ringStyle =
                    (saved.getOrNull(7) as? String)
                        ?.ifEmpty { null }
                        ?.let { name -> RingStyle.entries.firstOrNull { it.name == name } },
                soundPath = (saved.getOrNull(8) as? String)?.ifEmpty { null },
            )
        },
    )

internal fun encodeRules(rules: List<AlarmRule>): String =
    rules.joinToString(LINE_SEPARATOR) { rule ->
        listOf(
            rule.id.toString(),
            rule.defaultTime.toString(),
            if (rule.enabled) "1" else "0",
            rule.overrides.entries
                .sortedBy { it.key.value }
                .joinToString(OVERRIDE_SEPARATOR) { (day, time) -> "${day.name}=$time" },
            rule.startDate?.toString().orEmpty(),
            rule.endDate?.toString().orEmpty(),
        ).joinToString(FIELD_SEPARATOR)
    }

internal fun decodeRules(encoded: String): List<AlarmRule> {
    if (encoded.isEmpty()) return emptyList()
    return encoded.split(LINE_SEPARATOR).map { line ->
        val fields = line.split(FIELD_SEPARATOR)
        AlarmRule(
            id = fields[0].toLong(),
            defaultTime = LocalTime.parse(fields[1]),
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
