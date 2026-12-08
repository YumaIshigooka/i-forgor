package es.ishigooka.iforgor.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import es.ishigooka.iforgor.IForgorApp
import kotlinx.coroutines.launch
import java.time.Instant

/** Entry point for exact rule alarms and re-armed snoozes. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val pending = goAsync()
        val app = context.applicationContext as IForgorApp
        app.appScope.launch {
            try {
                runCatching {
                    when (intent.action) {
                        ACTION_ALARM -> {
                            val ruleId = intent.getLongExtra(EXTRA_RULE_ID, -1L)
                            val at = intent.getLongExtra(EXTRA_SCHEDULED_AT, -1L)
                            if (ruleId != -1L && at != -1L) {
                                app.container.runtime.onAlarm(ruleId, Instant.ofEpochMilli(at))
                            }
                        }

                        ACTION_SNOOZE_ALARM -> app.container.runtime.onSnoozeAlarm()

                        ACTION_RING_TIMEOUT -> {
                            val ids = intent.getLongArrayExtra(EXTRA_DOSE_IDS) ?: longArrayOf()
                            if (ids.isNotEmpty()) app.container.runtime.onRingTimeout(ids.toList())
                        }
                    }
                }.onFailure { Log.e(TAG, "alarm delivery failed", it) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "AlarmReceiver"
        const val ACTION_ALARM = "es.ishigooka.iforgor.action.ALARM"
        const val ACTION_SNOOZE_ALARM = "es.ishigooka.iforgor.action.SNOOZE_ALARM"
        const val ACTION_RING_TIMEOUT = "es.ishigooka.iforgor.action.RING_TIMEOUT"
        const val EXTRA_DOSE_IDS = "dose_ids"
        const val EXTRA_RULE_ID = "rule_id"
        const val EXTRA_SCHEDULED_AT = "scheduled_at"
    }
}
