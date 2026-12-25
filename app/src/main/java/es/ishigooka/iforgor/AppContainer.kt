package es.ishigooka.iforgor

import android.app.Application
import android.content.Context
import android.util.Log
import es.ishigooka.iforgor.alarm.AlarmRuntime
import es.ishigooka.iforgor.alarm.AlarmScheduler
import es.ishigooka.iforgor.alarm.DoseActionController
import es.ishigooka.iforgor.alarm.DoseActionRunner
import es.ishigooka.iforgor.alarm.NotificationCenter
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.RingActionController
import es.ishigooka.iforgor.alarm.RingSession
import es.ishigooka.iforgor.alarm.ScheduleEditor
import es.ishigooka.iforgor.alarm.SettingsWriteController
import es.ishigooka.iforgor.backup.BackupController
import es.ishigooka.iforgor.backup.ContentResolverBackupFiles
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import es.ishigooka.iforgor.home.HomeRoute
import es.ishigooka.iforgor.home.PillHome
import es.ishigooka.iforgor.read.HomeReads
import es.ishigooka.iforgor.time.AppTime
import es.ishigooka.iforgor.ui.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual composition root; no Hilt/DI framework. */
class AppContainer(
    context: Context,
    val appScope: CoroutineScope,
) {
    val time = AppTime()
    val db = Db(context)
    val repository = PillsRepository(db, time, readScope = appScope)
    val homeReads: HomeReads = repository
    val settings = SettingsStore(context)
    val widgets = WidgetUpdater(context, homeReads, appScope, settings.settings, time)
    val scheduler = AlarmScheduler(context, time)
    val notifications = NotificationCenter(context)
    val ringSession = RingSession()
    val runtime = AlarmRuntime(context, repository, settings, scheduler, notifications, ringSession, time)
    val scheduleEditor = ScheduleEditor(repository, runtime)
    val pillWrites = PillWriteController(scheduleEditor, appScope)
    val settingsWrites = SettingsWriteController(runtime, appScope)
    private val doseActionRunner = DoseActionRunner(appScope)
    val doseActions = DoseActionController(runtime, doseActionRunner)
    val ringActions = RingActionController(runtime, doseActionRunner)
    val backup =
        BackupController(
            store = repository,
            currentSettings = { settings.settings.value },
            importer = runtime,
            files = ContentResolverBackupFiles(context),
            scope = appScope,
        )

    /** Builds the per-Activity home module over the application-scoped services. */
    fun pillHome(initialRoute: HomeRoute): PillHome =
        PillHome(
            reads = homeReads,
            settings = settings.settings,
            time = time,
            pillWrites = pillWrites,
            settingsWrites = settingsWrites,
            doseActions = doseActions,
            backup = backup,
            initialRoute = initialRoute,
        )
}

class IForgorApp : Application() {
    val appScope =
        CoroutineScope(
            SupervisorJob() +
                Dispatchers.IO +
                CoroutineExceptionHandler { _, throwable ->
                    Log.e("IForgorApp", "app scope coroutine", throwable)
                },
        )
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)
        container.notifications.createChannels()
        container.widgets.start()
    }
}
