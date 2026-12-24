package es.ishigooka.iforgor.alarm

import android.app.Notification
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.instrumented.GrantNotificationPermissionRule
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.SeededDose
import es.ishigooka.iforgor.instrumented.activeNotifications
import es.ishigooka.iforgor.instrumented.awaitCondition
import es.ishigooka.iforgor.instrumented.awaitNotification
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.sendAction
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.instrumented.text
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class NotificationInstrumentationTest : InstrumentedAppTest() {
    @get:Rule
    val notificationPermission: GrantNotificationPermissionRule = GrantNotificationPermissionRule()

    private fun seedDue(name: String = "Aspirin"): SeededDose =
        runBlocking {
            seedDose(name = name, scheduledAt = Instant.now().minusSeconds(60))
        }

    private fun showRingNotification(seeded: SeededDose): Notification {
        runBlocking {
            targetApp.container.runtime.onRingServiceUnavailable(listOf(seeded.dose.id))
        }
        return runBlocking {
            awaitNotification("ring fallback notification") { it.channelId == "ring_fallback" }
        }.notification
    }

    private fun awaitAction(
        doseId: Long,
        status: DoseStatus,
    ) {
        runBlocking {
            awaitCondition("dose $doseId to become $status") {
                targetApp.container.repository.current().doses.any {
                    it.id == doseId && it.status == status
                }
            }
        }
    }

    private fun awaitRingGone() {
        runBlocking {
            awaitCondition("ring notification to clear") {
                activeNotifications().none { it.id == RingService.NOTIFICATION_ID }
            }
        }
    }

    @Test
    fun notificationTakenActionUpdatesDose() {
        val seeded = seedDue()
        val notification = showRingNotification(seeded)
        assertEquals(
            listOf(
                targetApp.getString(R.string.notification_taken),
                targetApp.getString(R.string.notification_snooze, 10),
                targetApp.getString(R.string.notification_skip),
            ),
            notification.actions?.map { it.title.toString() },
        )

        notification.sendAction(targetApp.getString(R.string.notification_taken))

        awaitAction(seeded.dose.id, DoseStatus.TAKEN)
        awaitRingGone()
        runBlocking { targetApp.container.repository.refresh() }
        assertEquals(
            DoseStatus.TAKEN,
            targetApp.container.repository
                .current()
                .doses
                .single()
                .status,
        )
    }

    @Test
    fun notificationSnoozeActionMovesDose() {
        val seeded = seedDue()
        val notification = showRingNotification(seeded)

        notification.sendAction(targetApp.getString(R.string.notification_snooze, 10))

        runBlocking {
            awaitCondition("dose to be snoozed") {
                targetApp.container.repository.current().doses.any {
                    it.id == seeded.dose.id && it.snoozedUntil != null
                }
            }
            awaitCondition("ring notification to clear") {
                activeNotifications().none { it.id == RingService.NOTIFICATION_ID }
            }
        }
        val dose =
            targetApp.container.repository
                .current()
                .doses
                .single()
        assertEquals(DoseStatus.PENDING, dose.status)
        assertNotNull(dose.snoozedUntil)
    }

    @Test
    fun notificationSkipActionSkipsDose() {
        val seeded = seedDue()
        val notification = showRingNotification(seeded)

        notification.sendAction(targetApp.getString(R.string.notification_skip))

        awaitAction(seeded.dose.id, DoseStatus.SKIPPED)
        awaitRingGone()
        runBlocking { targetApp.container.repository.refresh() }
        assertEquals(
            DoseStatus.SKIPPED,
            targetApp.container.repository
                .current()
                .doses
                .single()
                .status,
        )
    }

    @Test
    fun missedNotificationsGroupPerDoseAndTakenLateChangesOnlyOne() {
        targetApp.container.settings.update(AlarmSettings(autoSnoozeMax = 0))
        val first = seedDue(name = "Aspirin")
        val second = seedDue(name = "Metformin")

        runBlocking {
            targetApp.container.runtime.onRingTimeout(listOf(first.dose.id, second.dose.id))
        }
        val firstNotification =
            runBlocking {
                awaitNotification("first missed notification") {
                    it.text() == targetApp.getString(R.string.notification_missed_text, "Aspirin")
                }
            }
        val secondNotification =
            runBlocking {
                awaitNotification("second missed notification") {
                    it.text() == targetApp.getString(R.string.notification_missed_text, "Metformin")
                }
            }

        assertEquals("missed", firstNotification.notification.group)
        assertEquals("missed", secondNotification.notification.group)
        assertTrue(firstNotification.id != secondNotification.id)
        assertTrue(
            firstNotification.notification.actions?.any {
                it.title.toString() == targetApp.getString(R.string.notification_taken_late)
            } == true,
        )

        firstNotification.notification.sendAction(targetApp.getString(R.string.notification_taken_late))

        awaitAction(first.dose.id, DoseStatus.TAKEN)
        runBlocking {
            awaitCondition("the taken missed notification to clear") {
                activeNotifications().none { it.id == firstNotification.id }
            }
            awaitCondition("the other missed notification to remain") {
                activeNotifications().any { it.id == secondNotification.id }
            }
            awaitCondition("only the first dose to change") {
                val doses =
                    targetApp.container.repository
                        .current()
                        .doses
                        .associateBy { it.id }
                doses[first.dose.id]?.status == DoseStatus.TAKEN &&
                    doses[second.dose.id]?.status == DoseStatus.MISSED
            }
        }
    }

    @Test
    fun notificationTakenLateActionOnAnAgedMissedDoseReachesTheSourceGeneration() {
        val oldDate = LocalDate.now().minusDays(60)
        val seeded =
            runBlocking {
                val seeded =
                    seedDose(
                        name = "Aspirin",
                        scheduledAt =
                            oldDate
                                .atTime(12, 0)
                                .atZone(ZoneId.systemDefault())
                                .toInstant(),
                    )
                targetApp.container.repository.markMissed(seeded.dose.id, Instant.now())
                targetApp.container.repository.refresh()
                seeded
            }
        val repository = targetApp.container.repository
        val pill = runBlocking { repository.current().pills.single { it.id == seeded.pillId } }
        val oldDose = runBlocking { requireNotNull(repository.dose(seeded.dose.id)) }
        assertTrue(repository.current().doses.none { it.id == seeded.dose.id })

        targetApp.container.notifications.showMissed(oldDose, pill)
        val notification =
            runBlocking {
                awaitNotification("aged missed notification") {
                    it.text() == targetApp.getString(R.string.notification_missed_text, "Aspirin")
                }
            }.notification
        val beforeGeneration = repository.generation.value

        notification.sendAction(targetApp.getString(R.string.notification_taken_late))

        runBlocking {
            awaitCondition("the aged missed action to reach the source") {
                repository.generation.value > beforeGeneration
            }
            assertEquals(
                DoseStatus.TAKEN,
                repository
                    .dayRange(oldDate, oldDate)
                    .doses
                    .single()
                    .status,
            )
        }
    }
}
