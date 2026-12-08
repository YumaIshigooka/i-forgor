package es.ishigooka.iforgor.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import es.ishigooka.iforgor.IForgorApp
import kotlinx.coroutines.launch

/** Re-arms alarms and applies boot catch-up after boot, time or timezone changes. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> Unit

            else -> return
        }
        val pending = goAsync()
        val app = context.applicationContext as IForgorApp
        app.appScope.launch {
            try {
                app.container.runtime.onBoot()
            } finally {
                pending.finish()
            }
        }
    }
}
