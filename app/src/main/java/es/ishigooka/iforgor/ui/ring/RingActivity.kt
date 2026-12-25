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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionRuntime
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.common.SnapshotReadState
import es.ishigooka.iforgor.ui.common.SnapshotSession
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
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
        val app = application as IForgorApp
        setContent {
            IForgorTheme {
                RingRoute(
                    ids = doseIds,
                    locked = locked,
                    snapshotSource = app.container.repository,
                    settings = app.container.settings.settings,
                    actions = app.container.runtime,
                    time = app.container.time,
                    onClose = { finish() },
                )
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
    snapshotSource: SnapshotSource,
    settings: StateFlow<AlarmSettings>,
    actions: DoseActionRuntime,
    time: AppTime,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snapshotSession = remember(snapshotSource, scope) { SnapshotSession(snapshotSource, scope) }
    val snapshot by snapshotSession.snapshot.collectAsState()
    val readState by snapshotSession.readState.collectAsState()
    val currentSettings by settings.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var showSnoozeUntil by remember { mutableStateOf(false) }
    var snoozeRejected by remember { mutableStateOf(false) }
    var actionFailed by remember { mutableStateOf(false) }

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

    if (readState == SnapshotReadState.Loading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (readState == SnapshotReadState.Failed) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.ring_load_failed),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = snapshotSession::refresh) {
                Text(stringResource(R.string.action_retry))
            }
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
                    actions.onAction(UserAction.TAKEN, ids.toLongArray()) > 0
                }
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_taken))
        }
        Button(
            onClick = {
                submit {
                    actions.onSnooze(ids.toLongArray()).applied
                }
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_snooze, currentSettings.defaultSnoozeMinutes))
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
                    actions.onAction(UserAction.SKIPPED, ids.toLongArray()) > 0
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
                time
                    .now()
                    .plusSeconds(currentSettings.defaultSnoozeMinutes * 60L),
            pendingDoses = view.pendingDoses,
            rejected = snoozeRejected,
            busy = busy,
            onTargetChanged = { snoozeRejected = false },
            onConfirm = { until ->
                submit(
                    action = {
                        actions.onSnoozeUntil(ids.toLongArray(), until).applied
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
            appTime = time,
        )
    }
}
