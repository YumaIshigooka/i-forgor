package es.ishigooka.iforgor.ui.pills

import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.Schedule
import java.time.Instant
import java.time.ZoneId

/** Earliest upcoming occurrence among [rules], or null when none is armed. */
fun nextReminder(
    rules: List<AlarmRule>,
    now: Instant,
    zone: ZoneId,
): Instant? = rules.mapNotNull { Schedule.nextOccurrence(it, now, zone) }.minOrNull()

/** A paused pill has no armed reminder: the pill or every rule is switched off. */
fun isPaused(
    pill: Pill,
    rules: List<AlarmRule>,
): Boolean = !pill.active || rules.none { it.enabled }
