package es.ishigooka.iforgor.ui.pills

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import es.ishigooka.iforgor.AppContainer
import es.ishigooka.iforgor.ui.permissions.Permissions

/** List/editor routing for the home screen; one state, no navigation library. */
@Composable
fun PillApp(
    container: AppContainer,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingPillId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editorOpen = creating || editingPillId != null

    BackHandler(enabled = editorOpen) {
        creating = false
        editingPillId = null
    }

    if (editorOpen) {
        PillEditorScreen(
            pillId = editingPillId,
            repository = container.repository,
            scheduleEditor = container.scheduleEditor,
            onDone = {
                creating = false
                editingPillId = null
            },
            onCancel = {
                creating = false
                editingPillId = null
            },
            modifier = modifier,
        )
    } else {
        PillsScreen(
            repository = container.repository,
            scheduleEditor = container.scheduleEditor,
            permissions = permissions,
            onRequestNotifications = onRequestNotifications,
            onRequestExactAlarms = onRequestExactAlarms,
            onRequestFullScreen = onRequestFullScreen,
            onAdd = { creating = true },
            onEdit = { pillId -> editingPillId = pillId },
            modifier = modifier,
        )
    }
}
