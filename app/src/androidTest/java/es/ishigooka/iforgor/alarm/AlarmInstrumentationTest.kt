package es.ishigooka.iforgor.alarm

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.domain.Schedule
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.awaitCondition
import es.ishigooka.iforgor.instrumented.seedPill
import es.ishigooka.iforgor.instrumented.shellOutput
import es.ishigooka.iforgor.instrumented.targetApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@RunWith(AndroidJUnit4::class)
class AlarmInstrumentationTest : InstrumentedAppTest() {
    @Test
    fun schedulingRuleRegistersAlarmWithPlatform() {
        val zone = ZoneId.systemDefault()
        val ruleTime = LocalTime.now(zone).truncatedTo(ChronoUnit.MINUTES).plusHours(2)
        runBlocking {
            seedPill(name = "Aspirin", ruleTime = ruleTime)
            targetApp.container.runtime.onScheduleChanged()
        }

        val dump = shellOutput("dumpsys alarm")
        assertTrue(
            "dumpsys alarm did not contain the app's rule alarm:\n$dump",
            dump.lines().any { line ->
                line.contains(targetApp.packageName) && line.contains(AlarmReceiver.ACTION_ALARM)
            },
        )
    }

    @Test
    fun alarmBroadcastMaterializesScheduledDose() {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val ruleTime = LocalTime.now(zone).truncatedTo(ChronoUnit.MINUTES).plusHours(2)
        val seeded = runBlocking { seedPill(name = "Aspirin", ruleTime = ruleTime) }
        val scheduledAt = requireNotNull(Schedule.nextOccurrence(seeded.rule, now, zone))
        val intent =
            Intent(targetApp, AlarmReceiver::class.java)
                .setAction(AlarmReceiver.ACTION_ALARM)
                .putExtra(AlarmReceiver.EXTRA_RULE_ID, seeded.rule.id)
                .putExtra(AlarmReceiver.EXTRA_SCHEDULED_AT, scheduledAt.toEpochMilli())

        targetApp.sendBroadcast(intent)

        runBlocking {
            awaitCondition("the alarm broadcast to create the dose") {
                targetApp.container.repository.current().doses.any {
                    it.ruleId == seeded.rule.id && it.scheduledAt == scheduledAt
                }
            }
        }
    }
}
