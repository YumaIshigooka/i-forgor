package es.ishigooka.iforgor.ui.pills

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import es.ishigooka.iforgor.AppContainer
import es.ishigooka.iforgor.alarm.DoseActionState
import es.ishigooka.iforgor.alarm.SettingsWriteState
import es.ishigooka.iforgor.alarm.WriteState
import es.ishigooka.iforgor.ui.backup.BackupScreen
import es.ishigooka.iforgor.ui.history.HistoryScreen
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.settings.SettingsScreen

/**
 * Home routing: list, editor, settings, history and backup as one typed,
 * saveable route.
 *
 * Back policy is per route: the editor absorbs Back while a pill write runs,
 * settings absorbs it only while its own write runs, backup absorbs it while a
 * file operation or confirmation is pending, and closing a route drops only
 * that route's outcome.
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
    var route by rememberSaveable(stateSaver = HomeRouteSaver) {
        mutableStateOf<HomeRoute>(HomeRoute.List)
    }
    val pillWriteState by container.pillWrites.state.collectAsState()
    val settingsWriteState by container.settingsWrites.state.collectAsState()
    val doseActionState by container.doseActions.state.collectAsState()
    val backupState by container.backup.state.collectAsState()
    val settings by container.settings.settings.collectAsState()
    val pillBusy = pillWriteState is WriteState.Running
    val settingsBusy = settingsWriteState is SettingsWriteState.Running
    val doseBusy = doseActionState is DoseActionState.Running
    val backupBusy = backupState.busy

    BackHandler(enabled = route !is HomeRoute.List) {
        when (route) {
            is HomeRoute.Settings ->
                if (!settingsBusy) {
                    container.settingsWrites.consume()
                    route = HomeRoute.List
                }

            HomeRoute.History ->
                if (!doseBusy) {
                    container.doseActions.consume()
                    route = HomeRoute.List
                }

            HomeRoute.Backup ->
                if (!backupBusy) {
                    container.backup.consume()
                    route = HomeRoute.Settings
                }

            else ->
                if (!pillBusy) {
                    container.pillWrites.consume()
                    route = HomeRoute.List
                }
        }
    }

    when (val current = route) {
        is HomeRoute.Settings -> {
            SettingsScreen(
                initial = settings,
                writes = container.settingsWrites,
                onClose = {
                    container.settingsWrites.consume()
                    route = HomeRoute.List
                },
                onBackup = {
                    container.backup.consume()
                    route = HomeRoute.Backup
                },
                modifier = modifier,
            )
        }

        HomeRoute.Backup -> {
            BackupScreen(
                controller = container.backup,
                onClose = {
                    container.backup.consume()
                    route = HomeRoute.Settings
                },
                modifier = modifier,
            )
        }

        HomeRoute.History -> {
            HistoryScreen(
                repository = container.repository,
                actions = container.doseActions,
                onClose = {
                    container.doseActions.consume()
                    route = HomeRoute.List
                },
                modifier = modifier,
            )
        }

        HomeRoute.NewPill, is HomeRoute.EditPill -> {
            PillEditorScreen(
                pillId = (current as? HomeRoute.EditPill)?.pillId,
                repository = container.repository,
                pillWrites = container.pillWrites,
                onClose = {
                    container.pillWrites.consume()
                    route = HomeRoute.List
                },
                modifier = modifier,
            )
        }

        HomeRoute.List -> {
            PillsScreen(
                repository = container.repository,
                actions = container.doseActions,
                permissions = permissions,
                onRequestNotifications = onRequestNotifications,
                onRequestExactAlarms = onRequestExactAlarms,
                onRequestFullScreen = onRequestFullScreen,
                onAdd = {
                    container.doseActions.consume()
                    container.pillWrites.consume()
                    route = HomeRoute.NewPill
                },
                onEdit = { pillId ->
                    container.doseActions.consume()
                    container.pillWrites.consume()
                    route = HomeRoute.EditPill(pillId)
                },
                onSettings = {
                    container.settingsWrites.consume()
                    route = HomeRoute.Settings
                },
                onHistory = {
                    container.doseActions.consume()
                    route = HomeRoute.History
                },
                modifier = modifier,
            )
        }
    }
}
