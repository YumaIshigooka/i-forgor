package es.ishigooka.iforgor.ui.ring

import es.ishigooka.iforgor.domain.Dose
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Resolves the picked local date and time in [zone]. */
fun snoozeTarget(
    date: LocalDate,
    time: LocalTime,
    zone: ZoneId,
): Instant = date.atTime(time).atZone(zone).toInstant()

/**
 * The first pending dose that would supersede [target] (R2).
 *
 * Only doses of the ringing pills, scheduled after [now] and before the chosen
 * target, count. The runtime applies R2 when that dose fires; the picker only
 * warns the user before they pick it.
 */
fun crossingDose(
    upcoming: List<Dose>,
    now: Instant,
    target: Instant,
): Dose? =
    upcoming
        .filter { it.scheduledAt.isAfter(now) && it.scheduledAt.isBefore(target) }
        .minByOrNull { it.scheduledAt }
