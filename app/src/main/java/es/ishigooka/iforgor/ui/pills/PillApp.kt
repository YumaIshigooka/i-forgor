package es.ishigooka.iforgor.ui.pills

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.SettingsWriteController
import es.ishigooka.iforgor.backup.BackupController
import es.ishigooka.iforgor.data.CalendarSource
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.backup.BackupScreen
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.StateFlow

/**
 * The home UI's dependencies, resolved once by the Activity.
 *
 * The read seams stay narrow: screens receive [SnapshotSource] and
 * [CalendarSource], not the repository or the application container.
 */
class PillAppDependencies(
    val snapshotSource: SnapshotSource,
    val calendarSource: CalendarSource,
    val settings: StateFlow<AlarmSettings>,
    val time: AppTime,
    val pillWrites: PillWriteController,
    val settingsWrites: SettingsWriteController,
    val doseActions: DoseActionController,
    val backup: BackupController,
)

/**
 * Home routing: list, editor, settings and backup as one typed, saveable route.
 *
 * Back policy is per route: the editor absorbs Back while a pill write runs,
 * settings absorbs it only while its own write runs, backup absorbs it while a
 * file operation or confirmation is pending, and closing a route drops only
 * that route's outcome.
 */
@Composable
fun PillApp(
    dependencies: PillAppDependencies,
    permissions: Permissions,
    onRequestNotifications: () -> Unit,
    onRequestExactAlarms: () -> Unit,
    onRequestFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var route by rememberSaveable(stateSaver = HomeRouteSaver) {
        mutableStateOf<HomeRoute>(HomeRoute.List)
    }
    val pillWriteState by dependencies.pillWrites.state.collectAsState()
    val settingsWriteState by dependencies.settingsWrites.state.collectAsState()
    val backupState by dependencies.backup.state.collectAsState()
    val settings by dependencies.settings.collectAsState()
    val pillBusy = pillWriteState.running
    val settingsBusy = settingsWriteState.running
    val backupBusy = backupState.busy

    BackHandler(enabled = route !is HomeRoute.List) {
        when (route) {
            is HomeRoute.Settings ->
                if (!settingsBusy) {
                    dependencies.settingsWrites.consume()
                    route = HomeRoute.List
                }

            HomeRoute.Backup ->
                if (!backupBusy) {
                    dependencies.backup.consume()
                    route = HomeRoute.Settings
                }

            HomeRoute.List,
            HomeRoute.NewPill,
            is HomeRoute.EditPill,
            ->
                if (!pillBusy) {
                    dependencies.pillWrites.consume()
                    route = HomeRoute.List
                }
        }
    }

    when (val current = route) {
        is HomeRoute.Settings -> {
            SettingsScreen(
                initial = settings,
                writes = dependencies.settingsWrites,
                onClose = {
                    dependencies.settingsWrites.consume()
                    route = HomeRoute.List
                },
                onBackup = {
                    dependencies.backup.consume()
                    route = HomeRoute.Backup
                },
                modifier = modifier,
            )
        }

        HomeRoute.Backup -> {
            BackupScreen(
                controller = dependencies.backup,
                onClose = {
                    dependencies.backup.consume()
                    route = HomeRoute.Settings
                },
                modifier = modifier,
            )
        }

        HomeRoute.NewPill, is HomeRoute.EditPill -> {
            PillEditorScreen(
                pillId = (current as? HomeRoute.EditPill)?.pillId,
                snapshotSource = dependencies.snapshotSource,
                pillWrites = dependencies.pillWrites,
                onClose = {
                    dependencies.pillWrites.consume()
                    route = HomeRoute.List
                },
                modifier = modifier,
            )
        }

        HomeRoute.List -> {
            PillsScreen(
                snapshotSource = dependencies.snapshotSource,
                calendarSource = dependencies.calendarSource,
                actions = dependencies.doseActions,
                permissions = permissions,
                onRequestNotifications = onRequestNotifications,
                onRequestExactAlarms = onRequestExactAlarms,
                onRequestFullScreen = onRequestFullScreen,
                onAdd = {
                    dependencies.doseActions.consume()
                    dependencies.pillWrites.consume()
                    route = HomeRoute.NewPill
                },
                onEdit = { pillId ->
                    dependencies.doseActions.consume()
                    dependencies.pillWrites.consume()
                    route = HomeRoute.EditPill(pillId)
                },
                onSettings = {
                    dependencies.settingsWrites.consume()
                    route = HomeRoute.Settings
                },
                time = dependencies.time,
                modifier = modifier,
            )
        }
    }
}
