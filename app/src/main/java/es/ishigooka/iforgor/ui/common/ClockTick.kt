package es.ishigooka.iforgor.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Instant
import java.time.ZoneId

/** One tick of the app-shell clock: wall time plus the zone it was read in. */
data class ClockTick(
    val now: Instant,
    val zone: ZoneId,
)

/**
 * Re-reads wall time and the zone at each local minute boundary while the
 * screen is at least started. The tick pauses with the lifecycle, so a
 * backgrounded app is not polling the wall clock, and it resumes immediately
 * on return so labels never stay stale for a whole interval.
 */
@Composable
fun rememberClockTick(time: AppTime = AppTime.Default): ClockTick {
    var tick by remember(time) { mutableStateOf(ClockTick(time.now(), time.zone())) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, time) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (currentCoroutineContext().isActive) {
                val now = time.now()
                tick = ClockTick(now, time.zone())
                delay(millisUntilNextMinute(now))
            }
        }
    }
    return tick
}

internal fun millisUntilNextMinute(now: Instant): Long {
    val millis = now.toEpochMilli()
    return MILLIS_PER_MINUTE - Math.floorMod(millis, MILLIS_PER_MINUTE)
}

private const val MILLIS_PER_MINUTE = 60_000L
