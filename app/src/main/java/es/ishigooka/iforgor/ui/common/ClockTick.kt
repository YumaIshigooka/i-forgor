package es.ishigooka.iforgor.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/** One tick of the app-shell clock: wall time plus the zone it was read in. */
data class ClockTick(
    val now: Instant,
    val zone: ZoneId,
) {
    companion object {
        fun now(): ClockTick = ClockTick(Instant.now(), ZoneId.systemDefault())
    }
}

/**
 * Re-reads wall time and the zone periodically, so labels and day boundaries
 * follow midnight or a timezone change without a composable deciding policy.
 */
@Composable
fun rememberClockTick(): ClockTick {
    var tick by remember { mutableStateOf(ClockTick.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_TICK_MILLIS)
            tick = ClockTick.now()
        }
    }
    return tick
}

private const val CLOCK_TICK_MILLIS = 30_000L
