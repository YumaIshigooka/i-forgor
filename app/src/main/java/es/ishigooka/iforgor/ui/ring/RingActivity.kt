package es.ishigooka.iforgor.ui.ring

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Full-screen ring surface for FULL_SCREEN pills; notification taps also land here. */
class RingActivity : ComponentActivity() {
    private var doseIds by mutableStateOf<List<Long>>(emptyList())
    private var locked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SECURE,
        )
        locked = keyguardManager.isKeyguardLocked
        doseIds = intent.longArrayExtra(EXTRA_DOSE_IDS)
        setContent {
            IForgorTheme {
                RingRoute(doseIds, locked, onClose = { finish() })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        locked = keyguardManager.isKeyguardLocked
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        doseIds = intent.longArrayExtra(EXTRA_DOSE_IDS)
    }

    private val keyguardManager: KeyguardManager
        get() = getSystemService(KeyguardManager::class.java)

    private fun android.content.Intent.longArrayExtra(key: String): List<Long> =
        getLongArrayExtra(key)?.toList().orEmpty()

    companion object {
        const val EXTRA_DOSE_IDS = "dose_ids"
    }
}

@Composable
internal fun RingRoute(
    ids: List<Long>,
    locked: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as IForgorApp
    val snapshot by app.container.repository.snapshot
        .collectAsState()
    val settings by app.container.settings.settings
        .collectAsState()
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showSnoozeUntil by remember { mutableStateOf(false) }
    var snoozeRejected by remember { mutableStateOf(false) }
    var actionFailed by remember { mutableStateOf(false) }

    LaunchedEffect(ids) {
        app.container.repository.refresh()
        loaded = true
    }

    val view = remember(snapshot, ids) { ringView(snapshot, ids) }

    /** Closes only when the runtime applied the action; a rejection keeps the ring up. */
    fun submit(
        onRejected: () -> Unit = { actionFailed = true },
        action: suspend () -> Boolean,
    ) {
        if (busy) return
        busy = true
        actionFailed = false
        scope.launch {
            val applied =
                try {
                    action()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    false
                }
            busy = false
            if (applied) onClose() else onRejected()
        }
    }

    if (!loaded) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (view == null) {
        Text(
            text = stringResource(R.string.ring_empty),
            modifier = Modifier.padding(24.dp),
        )
        LaunchedEffect(Unit) { onClose() }
        return
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.ring_title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        if (locked) {
            Text(
                text = stringResource(R.string.ring_locked_message),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            view.doses.forEach { dose ->
                Text(
                    text =
                        view.pills[dose.pillId]?.name
                            ?: stringResource(R.string.notification_missed_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
        }
        if (actionFailed) {
            Text(
                text = stringResource(R.string.ring_action_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(
            onClick = {
                submit {
                    app.container.runtime.onAction(UserAction.TAKEN, ids.toLongArray()) > 0
                }
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_taken))
        }
        Button(
            onClick = {
                submit {
                    app.container.runtime
                        .onSnooze(ids.toLongArray())
                        .applied
                }
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_snooze, settings.defaultSnoozeMinutes))
        }
        Button(
            onClick = {
                snoozeRejected = false
                showSnoozeUntil = true
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.snooze_until_action))
        }
        Button(
            onClick = {
                submit {
                    app.container.runtime.onAction(UserAction.SKIPPED, ids.toLongArray()) > 0
                }
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_skip))
        }
    }

    if (showSnoozeUntil) {
        SnoozeUntilDialog(
            initialTarget =
                app.container.time
                    .now()
                    .plusSeconds(settings.defaultSnoozeMinutes * 60L),
            pendingDoses = view.pendingDoses,
            rejected = snoozeRejected,
            busy = busy,
            onTargetChanged = { snoozeRejected = false },
            onConfirm = { until ->
                submit(
                    action = {
                        app.container.runtime
                            .onSnoozeUntil(ids.toLongArray(), until)
                            .applied
                    },
                    onRejected = { snoozeRejected = true },
                )
            },
            onDismiss = {
                if (!busy) {
                    showSnoozeUntil = false
                    snoozeRejected = false
                }
            },
            appTime = app.container.time,
        )
    }
}
