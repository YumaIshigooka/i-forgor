package es.ishigooka.iforgor.ui.ring

import android.app.Activity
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.launch
import java.time.Instant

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
                RingRoute(doseIds, locked)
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
private fun RingRoute(
    ids: List<Long>,
    locked: Boolean,
) {
    val context = LocalContext.current
    val app = context.applicationContext as IForgorApp
    var doses by remember { mutableStateOf<List<Dose>>(emptyList()) }
    var pills by remember { mutableStateOf<Map<Long, Pill>>(emptyMap()) }
    var showSnoozeUntil by remember { mutableStateOf(false) }
    var upcoming by remember { mutableStateOf<List<Dose>>(emptyList()) }
    val settings by app.container.settings.settings
        .collectAsState()
    val snoozeMinutes = settings.defaultSnoozeMinutes

    LaunchedEffect(ids) {
        app.container.repository.refresh()
        val snapshot = app.container.repository.current()
        doses = snapshot.doses.filter { it.id in ids }
        pills = snapshot.pills.associateBy { it.id }
        if (doses.isEmpty()) (context as? Activity)?.finish()
    }

    if (doses.isEmpty()) {
        Text(
            text = stringResource(R.string.ring_empty),
            modifier = Modifier.padding(24.dp),
        )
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
        )
        if (locked) {
            Text(
                text = stringResource(R.string.ring_locked_message),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            doses.forEach { dose ->
                Text(
                    text =
                        pills[dose.pillId]?.name
                            ?: stringResource(R.string.notification_missed_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
        }
        Button(
            onClick = {
                app.appScope.launch {
                    app.container.runtime.onAction(UserAction.TAKEN, ids.toLongArray(), fromRing = true)
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_taken))
        }
        Button(
            onClick = {
                app.appScope.launch {
                    app.container.runtime.onSnooze(ids.toLongArray())
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_snooze, snoozeMinutes))
        }
        Button(
            onClick = {
                val now = Instant.now()
                val ringingPillIds = doses.map { it.pillId }.toSet()
                upcoming =
                    app.container.repository
                        .current()
                        .doses
                        .filter {
                            it.status == DoseStatus.PENDING &&
                                it.pillId in ringingPillIds &&
                                it.id !in ids &&
                                it.scheduledAt.isAfter(now)
                        }
                showSnoozeUntil = true
            },
        ) {
            Text(stringResource(R.string.snooze_until_action))
        }
        Button(
            onClick = {
                app.appScope.launch {
                    app.container.runtime.onAction(UserAction.SKIPPED, ids.toLongArray(), fromRing = true)
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_skip))
        }
    }

    if (showSnoozeUntil) {
        val now = Instant.now()
        SnoozeUntilDialog(
            now = now,
            initialTarget = now.plusSeconds(snoozeMinutes * 60L),
            upcoming = upcoming,
            onConfirm = { until ->
                app.appScope.launch {
                    app.container.runtime.onSnoozeUntil(ids.toLongArray(), until)
                    (context as? Activity)?.finish()
                }
            },
            onDismiss = { showSnoozeUntil = false },
        )
    }
}
