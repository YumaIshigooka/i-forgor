package es.ishigooka.iforgor.time

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The app's single wall-clock and timezone seam.
 *
 * Production uses the system clock and re-reads the system zone on every call,
 * so a timezone change is observed without rebuilding this object. Tests pass
 * fixed or mutable providers instead of reaching for the system clock.
 */
class AppTime(
    private val nowProvider: () -> Instant = { Instant.now() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    fun now(): Instant = nowProvider()

    fun zone(): ZoneId = zoneProvider()

    fun today(): LocalDate = now().atZone(zone()).toLocalDate()

    companion object {
        /** Shared production default for composables and optional test constructors. */
        val Default = AppTime()

        fun fixed(
            clock: Clock,
            zone: ZoneId = clock.zone,
        ): AppTime = AppTime(nowProvider = { clock.instant() }, zoneProvider = { zone })
    }
}
