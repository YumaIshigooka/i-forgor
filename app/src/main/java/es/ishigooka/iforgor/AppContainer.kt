package es.ishigooka.iforgor

import android.app.Application
import android.content.Context
import es.ishigooka.iforgor.alarm.AlarmRuntime
import es.ishigooka.iforgor.alarm.AlarmScheduler
import es.ishigooka.iforgor.alarm.NotificationCenter
import es.ishigooka.iforgor.data.Db
import es.ishigooka.iforgor.data.PillsRepository
import es.ishigooka.iforgor.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual composition root; no Hilt/DI framework. */
class AppContainer(
    context: Context,
) {
    val db = Db(context)
    val repository = PillsRepository(db)
    val settings = SettingsStore(context)
    val scheduler = AlarmScheduler(context)
    val notifications = NotificationCenter(context)
    val runtime = AlarmRuntime(context, repository, settings, scheduler, notifications)
}

class IForgorApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifications.createChannels()
        // Re-arm after a force-stop without duplicating BootReceiver's
        // catch-up ring. BootReceiver owns boot-time evaluation.
        appScope.launch {
            container.repository.refresh()
            container.scheduler.scheduleAll(container.repository.current().rules)
        }
    }
}
