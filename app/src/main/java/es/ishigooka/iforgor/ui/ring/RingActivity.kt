package es.ishigooka.iforgor.ui.ring

import android.app.Activity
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.launch

/** Full-screen ring surface for FULL_SCREEN pills; notification taps also land here. */
class RingActivity : ComponentActivity() {
    private var doseIds by mutableStateOf<List<Long>>(emptyList())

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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        doseIds = intent.longArrayExtra(EXTRA_DOSE_IDS)
        setContent {
            IForgorTheme {
                RingRoute(doseIds)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        doseIds = intent.longArrayExtra(EXTRA_DOSE_IDS)
    }

    private fun android.content.Intent.longArrayExtra(key: String): List<Long> =
        getLongArrayExtra(key)?.toList().orEmpty()

    companion object {
        const val EXTRA_DOSE_IDS = "dose_ids"
    }
}

@Composable
private fun RingRoute(ids: List<Long>) {
    val context = LocalContext.current
    val app = context.applicationContext as IForgorApp
    val scope = rememberCoroutineScope()
    var doses by remember { mutableStateOf<List<Dose>>(emptyList()) }
    var pills by remember { mutableStateOf<Map<Long, Pill>>(emptyMap()) }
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
        doses.forEach { dose ->
            Text(
                text = pills[dose.pillId]?.name ?: stringResource(R.string.notification_missed_title),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Button(
            onClick = {
                scope.launch {
                    app.container.runtime.onAction(UserAction.TAKEN, ids.toLongArray(), fromRing = true)
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_taken))
        }
        Button(
            onClick = {
                scope.launch {
                    app.container.runtime.onSnooze(ids.toLongArray())
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_snooze, snoozeMinutes))
        }
        Button(
            onClick = {
                scope.launch {
                    app.container.runtime.onAction(UserAction.SKIPPED, ids.toLongArray(), fromRing = true)
                    (context as? Activity)?.finish()
                }
            },
        ) {
            Text(stringResource(R.string.notification_skip))
        }
    }
}
