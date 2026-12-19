package es.ishigooka.iforgor.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.launch

/** Handles Taken/Snooze/Skip from ring and missed notifications. */
class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val pending = goAsync()
        val app = context.applicationContext as IForgorApp
        val ids = intent.getLongArrayExtra(EXTRA_DOSE_IDS) ?: longArrayOf()
        app.appScope.launch {
            try {
                runCatching {
                    when (intent.action) {
                        ACTION_TAKEN -> app.container.runtime.onAction(UserAction.TAKEN, ids)
                        ACTION_SKIP -> app.container.runtime.onAction(UserAction.SKIPPED, ids)
                        ACTION_SNOOZE -> app.container.runtime.onSnooze(ids)
                        ACTION_RING_DISMISSED -> app.container.runtime.onRingTimeout(ids.toList())
                        ACTION_MISSED_DISMISSED -> app.container.notifications.pruneMissedGroup()
                    }
                }.onFailure { Log.e(TAG, "notification action failed", it) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "AlarmActionReceiver"
        const val ACTION_TAKEN = "es.ishigooka.iforgor.action.TAKEN"
        const val ACTION_SKIP = "es.ishigooka.iforgor.action.SKIP"
        const val ACTION_SNOOZE = "es.ishigooka.iforgor.action.SNOOZE"
        const val ACTION_RING_DISMISSED = "es.ishigooka.iforgor.action.RING_DISMISSED"
        const val ACTION_MISSED_DISMISSED = "es.ishigooka.iforgor.action.MISSED_DISMISSED"
        const val EXTRA_DOSE_IDS = "dose_ids"
    }
}
