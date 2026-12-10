package es.ishigooka.iforgor.ui.pills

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

/**
 * List/editor routing for the home screen; one state, no navigation library.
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
    var editorTarget by rememberSaveable { mutableLongStateOf(CLOSED) }
    val writeState by container.pillWrites.state.collectAsState()
    val busy = writeState is WriteState.Running
    val editorOpen = editorTarget != CLOSED
    val closeEditor = {
        container.pillWrites.consume()
        editorTarget = CLOSED
    }

    BackHandler(enabled = editorOpen) {
        if (!busy) closeEditor()
    }

    if (editorOpen) {
        PillEditorScreen(
            pillId = editorTarget.takeIf { it > 0L },
            repository = container.repository,
            pillWrites = container.pillWrites,
            onClose = closeEditor,
            modifier = modifier,
        )
    } else {
        PillsScreen(
            repository = container.repository,
            pillWrites = container.pillWrites,
            permissions = permissions,
            onRequestNotifications = onRequestNotifications,
            onRequestExactAlarms = onRequestExactAlarms,
            onRequestFullScreen = onRequestFullScreen,
            onAdd = {
                container.pillWrites.consume()
                editorTarget = NEW_PILL
            },
            onEdit = { pillId ->
                container.pillWrites.consume()
                editorTarget = pillId
            },
            modifier = modifier,
        )
    }
}

/** The editor is closed; any other value is a pill id, or [NEW_PILL]. */
private const val CLOSED = 0L
private const val NEW_PILL = -1L
