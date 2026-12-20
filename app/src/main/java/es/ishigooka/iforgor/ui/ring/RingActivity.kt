package es.ishigooka.iforgor.ui.ring

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CancellationException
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
        RingSurface {
            CircularProgressIndicator()
        }
        return
    }

    if (view == null) {
        RingSurface {
            Text(
                text = stringResource(R.string.ring_empty),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
        LaunchedEffect(Unit) { onClose() }
        return
    }

    RingSurface {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.ring_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(28.dp))
        if (locked) {
            Text(
                text = stringResource(R.string.ring_locked_message),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                view.doses.forEach { dose ->
                    Text(
                        text =
                            view.pills[dose.pillId]?.name
                                ?: stringResource(R.string.notification_missed_title),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (actionFailed) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.ring_action_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(Modifier.height(36.dp))
        Column(
            modifier =
                Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = {
                    submit {
                        app.container.runtime.onAction(UserAction.TAKEN, ids.toLongArray()) > 0
                    }
                },
                enabled = !busy,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
            ) {
                Text(stringResource(R.string.notification_taken))
            }
            OutlinedButton(
                onClick = {
                    submit {
                        app.container.runtime
                            .onSnooze(ids.toLongArray())
                            .applied
                    }
                },
                enabled = !busy,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
            ) {
                Text(stringResource(R.string.notification_snooze, settings.defaultSnoozeMinutes))
            }
            OutlinedButton(
                onClick = {
                    snoozeRejected = false
                    showSnoozeUntil = true
                },
                enabled = !busy,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
            ) {
                Text(stringResource(R.string.snooze_until_action))
            }
            TextButton(
                onClick = {
                    submit {
                        app.container.runtime.onAction(UserAction.SKIPPED, ids.toLongArray()) > 0
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.notification_skip))
            }
        }
    }

    if (showSnoozeUntil) {
        SnoozeUntilDialog(
            initialTarget = Instant.now().plusSeconds(settings.defaultSnoozeMinutes * 60L),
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
        )
    }
}

/**
 * The full-screen surface shared by loading, empty and active ring states.
 *
 * Content is centered in the safe area, but can scroll when a large font or a
 * merged ring makes it taller than the viewport. The first version of this
 * screen laid every child out at the top-left because it used a plain Column
 * without an alignment; the surface is the alignment seam for the whole screen.
 *
 * The gradient is drawn directly rather than by a Material Surface, so this
 * seam also supplies the theme's content color. Without it, uncoloured text
 * such as the pill name falls back to black and disappears against the dark
 * gradient.
 */
@Composable
private fun RingSurface(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val top = lerp(colors.surface, colors.primaryContainer, 0.35f)
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(top, colors.surface)))
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}
