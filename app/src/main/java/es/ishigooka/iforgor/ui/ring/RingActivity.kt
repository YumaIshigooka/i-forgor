package es.ishigooka.iforgor.ui.ring

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionOutcome
import es.ishigooka.iforgor.alarm.RingActionController
import es.ishigooka.iforgor.alarm.RingActionKind
import es.ishigooka.iforgor.alarm.RingActionState
import es.ishigooka.iforgor.alarm.finishedFor
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.read.SnapshotReadState
import es.ishigooka.iforgor.read.SnapshotReads
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.common.snapshotReadGate
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Full-screen ring surface for FULL_SCREEN pills; notification taps also land here. */
class RingActivity : ComponentActivity() {
    private var doseIds by mutableStateOf<List<Long>>(emptyList())
    private var locked by mutableStateOf(false)
    private var sessionId by mutableStateOf("")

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
        val restoredSession = savedInstanceState?.getString(KEY_RING_SESSION)
        sessionId = restoredSession ?: UUID.randomUUID().toString()
        if (restoredSession == null) {
            app.container.ringActions.startRing()
        }
        if (app.container.homeReads.readState.value != SnapshotReadState.Loaded) {
            app.container.homeReads.retry()
        }
        setContent {
            IForgorTheme {
                RingRoute(
                    ids = doseIds,
                    locked = locked,
                    sessionId = sessionId,
                    snapshotReads = app.container.homeReads,
                    settings = app.container.settings.settings,
                    actions = app.container.ringActions,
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
        val newIds = intent.longArrayExtra(EXTRA_DOSE_IDS)
        if (newIds != doseIds) {
            sessionId = UUID.randomUUID().toString()
            (application as IForgorApp).container.ringActions.startRing()
        }
        doseIds = newIds
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_RING_SESSION, sessionId)
    }

    private val keyguardManager: KeyguardManager
        get() = getSystemService(KeyguardManager::class.java)

    private fun android.content.Intent.longArrayExtra(key: String): List<Long> =
        getLongArrayExtra(key)?.toList().orEmpty()

    companion object {
        const val EXTRA_DOSE_IDS = "dose_ids"
        private const val KEY_RING_SESSION = "ring_session"
    }
}

@Composable
internal fun RingRoute(
    ids: List<Long>,
    locked: Boolean,
    sessionId: String,
    snapshotReads: SnapshotReads,
    settings: StateFlow<AlarmSettings>,
    actions: RingActionController,
    time: AppTime,
    onClose: () -> Unit,
) {
    val snapshot by snapshotReads.snapshot.collectAsState()
    val readState by snapshotReads.readState.collectAsState()
    val currentSettings by settings.collectAsState()
    val actionState by actions.state.collectAsState()
    val busy by actions.busy.collectAsState()
    var showSnoozeUntil by remember { mutableStateOf(false) }
    val finished = actionState.finishedFor(sessionId)
    val actionError =
        when {
            finished == null || finished.kind == RingActionKind.SNOOZE_UNTIL -> null
            finished.outcome == DoseActionOutcome.Rejected -> stringResource(R.string.ring_action_failed)
            finished.outcome is DoseActionOutcome.Failed -> stringResource(R.string.history_action_failed)
            else -> null
        }
    val snoozeRejected =
        finished?.kind == RingActionKind.SNOOZE_UNTIL &&
            finished.outcome == DoseActionOutcome.Rejected
    val snoozeFailed =
        finished?.kind == RingActionKind.SNOOZE_UNTIL &&
            finished.outcome is DoseActionOutcome.Failed

    val view = remember(snapshot, ids) { ringView(snapshot, ids) }

    LaunchedEffect(finished) {
        if (finished?.outcome == DoseActionOutcome.Applied) {
            actions.consume(sessionId)
            onClose()
        }
    }

    if (
        snapshotReadGate(
            readState = readState,
            errorMessage = stringResource(R.string.ring_load_failed),
            onRetry = { snapshotReads.retry() },
            onDismiss = onClose,
            dismissLabel = stringResource(R.string.action_close),
            modifier = Modifier.fillMaxSize(),
        )
    ) {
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
        if (actionError != null) {
            Text(
                text = actionError,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(
            onClick = { actions.take(sessionId, ids.toLongArray()) },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_taken))
        }
        Button(
            onClick = { actions.snooze(sessionId, ids.toLongArray()) },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.notification_snooze, currentSettings.defaultSnoozeMinutes))
        }
        Button(
            onClick = {
                actions.consumeError(sessionId)
                showSnoozeUntil = true
            },
            enabled = !busy,
        ) {
            Text(stringResource(R.string.snooze_until_action))
        }
        Button(
            onClick = { actions.skip(sessionId, ids.toLongArray()) },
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
            failed = snoozeFailed,
            busy = busy,
            onTargetChanged = { actions.consumeError(sessionId) },
            onConfirm = { until ->
                actions.snoozeUntil(sessionId, ids.toLongArray(), until)
            },
            onDismiss = {
                if (!busy) {
                    actions.consumeError(sessionId)
                    showSnoozeUntil = false
                }
            },
            appTime = time,
        )
    }
}
