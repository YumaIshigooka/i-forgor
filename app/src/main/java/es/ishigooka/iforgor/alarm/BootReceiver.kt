package es.ishigooka.iforgor.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import es.ishigooka.iforgor.IForgorApp
import kotlinx.coroutines.launch

/** Re-arms alarms and applies boot catch-up after boot, time or timezone changes. */
class BootReceiver : BroadcastReceiver() {
    private companion object {
        const val TAG = "BootReceiver"
        const val ACTION_EXACT_ALARM_PERMISSION_STATE =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val action = intent.action
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_EXACT_ALARM_PERMISSION_STATE,
            -> Unit

            else -> return
        }
        // Android 15 forbids a BOOT_COMPLETED receiver from starting a
        // mediaPlayback FGS. Boot and exact-permission broadcasts therefore
        // post a notification instead; the other actions are exempt.
        val allowService =
            action != Intent.ACTION_BOOT_COMPLETED &&
                action != ACTION_EXACT_ALARM_PERMISSION_STATE
        val pending = goAsync()
        val app = context.applicationContext as IForgorApp
        app.appScope.launch {
            try {
                runCatching { app.container.runtime.onBoot(allowService) }
                    .onFailure { Log.e(TAG, "boot catch-up failed", it) }
                runCatching { app.container.widgets.refresh() }
                    .onFailure { Log.e(TAG, "widget refresh failed", it) }
            } finally {
                pending.finish()
            }
        }
    }
}
