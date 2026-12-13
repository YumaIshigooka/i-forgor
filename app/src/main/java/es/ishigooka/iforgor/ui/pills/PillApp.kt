package es.ishigooka.iforgor.ui.pills

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import es.ishigooka.iforgor.AppContainer
import es.ishigooka.iforgor.alarm.WriteState
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.settings.SettingsScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Home routing: list, editor and settings, in one saveable route value.
 *
 * Back is absorbed while a write is running: the editor stays until the
 * app-scoped write reports an outcome, so the write is never orphaned.
 */
@Composable
fun PillApp(
    container: AppContainer,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var route by rememberSaveable { mutableLongStateOf(ROUTE_LIST) }
    val writeState by container.pillWrites.state.collectAsState()
    val settings by container.settings.settings.collectAsState()
    val busy = writeState is WriteState.Running
    val settingsOpen = route == ROUTE_SETTINGS
    val editorOpen = route != ROUTE_LIST && !settingsOpen

    BackHandler(enabled = route != ROUTE_LIST) {
        if (!busy) {
            container.pillWrites.consume()
            route = ROUTE_LIST
        }
    }

    when {
        settingsOpen -> {
            SettingsScreen(
                initial = settings,
                onSave = { updated ->
                    container.settings.update(updated)
                    // Persisted already; the reconcile re-arms with the new
                    // grace/timeout even if the screen closes immediately.
                    container.appScope.launch {
                        try {
                            container.runtime.onScheduleChanged()
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (error: Throwable) {
                            Log.w(TAG, "settings reconcile failed", error)
                        }
                    }
                    route = ROUTE_LIST
                },
                onClose = { route = ROUTE_LIST },
                modifier = modifier,
            )
        }

        editorOpen -> {
            PillEditorScreen(
                pillId = route.takeIf { it > 0L },
                repository = container.repository,
                pillWrites = container.pillWrites,
                onClose = {
                    container.pillWrites.consume()
                    route = ROUTE_LIST
                },
                modifier = modifier,
            )
        }

        else -> {
            PillsScreen(
                repository = container.repository,
                pillWrites = container.pillWrites,
                permissions = permissions,
                onRequestNotifications = onRequestNotifications,
                onRequestExactAlarms = onRequestExactAlarms,
                onRequestFullScreen = onRequestFullScreen,
                onAdd = {
                    container.pillWrites.consume()
                    route = ROUTE_NEW_PILL
                },
                onEdit = { pillId ->
                    container.pillWrites.consume()
                    route = pillId
                },
                onSettings = { route = ROUTE_SETTINGS },
                modifier = modifier,
            )
        }
    }
}

private const val TAG = "PillApp"
private const val ROUTE_LIST = 0L
private const val ROUTE_NEW_PILL = -1L
private const val ROUTE_SETTINGS = -2L
