package es.ishigooka.iforgor.ui.pills

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import es.ishigooka.iforgor.home.HomeRoute
import es.ishigooka.iforgor.home.PillHome
import es.ishigooka.iforgor.ui.backup.BackupScreen
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.settings.SettingsScreen

/**
 * Home rendering over the [PillHome] module.
 *
 * Route, Back policy and write-state ownership live in [PillHome]; this
 * composable only maps the module's state to the screens.
 */
@Composable
fun PillApp(
    home: PillHome,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val route by home.route.collectAsState()
    val settings by home.settings.collectAsState()

    BackHandler(enabled = route !is HomeRoute.List) {
        home.back()
    }

    when (val current = route) {
        is HomeRoute.Settings -> {
            SettingsScreen(
                initial = settings,
                writes = home.settingsWrites,
                onClose = home::closeSettings,
                onBackup = home::openBackup,
                modifier = modifier,
            )
        }

        HomeRoute.Backup -> {
            BackupScreen(
                controller = home.backup,
                onClose = home::closeBackup,
                modifier = modifier,
            )
        }

        HomeRoute.NewPill, is HomeRoute.EditPill -> {
            PillEditorScreen(
                pillId = (current as? HomeRoute.EditPill)?.pillId,
                snapshotReads = home.reads,
                pillWrites = home.pillWrites,
                onClose = home::closeEditor,
                modifier = modifier,
            )
        }

        HomeRoute.List -> {
            PillsScreen(
                snapshotReads = home.reads,
                calendarReads = home.reads,
                actions = home.doseActions,
                permissions = permissions,
                onRequestNotifications = onRequestNotifications,
                onRequestExactAlarms = onRequestExactAlarms,
                onRequestFullScreen = onRequestFullScreen,
                onAdd = home::openNewPill,
                onEdit = home::openEditPill,
                onSettings = home::openSettings,
                modifier = modifier,
                time = home.time,
            )
        }
    }
}
