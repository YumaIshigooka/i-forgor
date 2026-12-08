package es.ishigooka.iforgor.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
                when (intent.action) {
                    ACTION_ALARM -> {
                        val ruleId = intent.getLongExtra(EXTRA_RULE_ID, -1L)
                        val at = intent.getLongExtra(EXTRA_SCHEDULED_AT, -1L)
                        if (ruleId != -1L && at != -1L) {
                            app.container.runtime.onAlarm(ruleId, Instant.ofEpochMilli(at))
                        }
                    }

                    ACTION_SNOOZE_ALARM -> {
                        val doseId = intent.getLongExtra(EXTRA_DOSE_ID, -1L)
                        if (doseId != -1L) app.container.runtime.onSnoozeAlarm(doseId)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_ALARM = "es.ishigooka.iforgor.action.ALARM"
        const val ACTION_SNOOZE_ALARM = "es.ishigooka.iforgor.action.SNOOZE_ALARM"
        const val EXTRA_RULE_ID = "rule_id"
        const val EXTRA_SCHEDULED_AT = "scheduled_at"
        const val EXTRA_DOSE_ID = "dose_id"
    }
}
