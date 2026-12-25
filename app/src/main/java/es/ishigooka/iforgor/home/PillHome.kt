package es.ishigooka.iforgor.home

import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.SettingsWriteController
import es.ishigooka.iforgor.backup.BackupController
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.read.HomeReads
import es.ishigooka.iforgor.time.AppTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The home module: its route, Back policy, and write-state ownership.
 *
 * The Activity creates one per lifecycle and saves [route] in its instance
 * state. The reads and the writers are application-scoped, so recreating this
 * module keeps the snapshot, pending writes and controllers intact.
 */
class PillHome(
    val reads: HomeReads,
    val settings: StateFlow<AlarmSettings>,
    val time: AppTime,
    val pillWrites: PillWriteController,
    val settingsWrites: SettingsWriteController,
    val doseActions: DoseActionController,
    val backup: BackupController,
    initialRoute: HomeRoute = HomeRoute.List,
) {
    private val _route = MutableStateFlow(initialRoute)
    val route: StateFlow<HomeRoute> = _route.asStateFlow()

    fun openNewPill() {
        doseActions.consume()
        pillWrites.consume()
        _route.value = HomeRoute.NewPill
    }

    fun openEditPill(pillId: Long) {
        doseActions.consume()
        pillWrites.consume()
        _route.value = HomeRoute.EditPill(pillId)
    }

    fun openSettings() {
        settingsWrites.consume()
        _route.value = HomeRoute.Settings
    }

    fun openBackup() {
        backup.consume()
        _route.value = HomeRoute.Backup
    }

    fun closeEditor() {
        pillWrites.consume()
        _route.value = HomeRoute.List
    }

    fun closeSettings() {
        settingsWrites.consume()
        _route.value = HomeRoute.List
    }

    fun closeBackup() {
        backup.consume()
        _route.value = HomeRoute.Settings
    }

    /** The system Back action; a running write keeps the current route open. */
    fun back() {
        when (_route.value) {
            HomeRoute.List -> Unit
            HomeRoute.Settings ->
                if (!settingsWrites.state.value.running) {
                    closeSettings()
                }

            HomeRoute.Backup ->
                if (!backup.state.value.busy) {
                    closeBackup()
                }

            HomeRoute.NewPill,
            is HomeRoute.EditPill,
            ->
                if (!pillWrites.state.value.running) {
                    closeEditor()
                }
        }
    }
}
