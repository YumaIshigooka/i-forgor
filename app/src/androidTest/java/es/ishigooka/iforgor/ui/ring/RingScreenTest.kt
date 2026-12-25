package es.ishigooka.iforgor.ui.ring

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.DoseActionRunner
import es.ishigooka.iforgor.alarm.RingActionController
import es.ishigooka.iforgor.alarm.RingActions
import es.ishigooka.iforgor.alarm.SnoozeOutcome
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.instrumented.FailingSnapshotReads
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.SeededDose
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class RingScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class GatedRingRuntime : RingActions {
        val gate = CompletableDeferred<Unit>()

        override suspend fun onAction(
            action: UserAction,
            doseIds: LongArray,
        ): Int {
            gate.await()
            return doseIds.size
        }

        override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome = SnoozeOutcome(emptyList())

        override suspend fun onSnoozeUntil(
            doseIds: LongArray,
            until: Instant,
        ): SnoozeOutcome = SnoozeOutcome(emptyList())
    }

    private fun seedDue(): SeededDose =
        runBlocking {
            seedDose(name = "Aspirin", scheduledAt = Instant.now().minusSeconds(60))
        }

    private fun ring(
        doseId: Long,
        locked: Boolean = false,
        onClose: () -> Unit = {},
        sessionId: String = UUID.randomUUID().toString(),
    ) {
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RingRoute(
                        ids = listOf(doseId),
                        locked = locked,
                        sessionId = sessionId,
                        snapshotReads = targetApp.container.homeReads,
                        settings = targetApp.container.settings.settings,
                        actions = targetApp.container.ringActions,
                        time = targetApp.container.time,
                        onClose = onClose,
                    )
                }
            }
        }
    }

    private fun awaitRingScreen() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(targetApp.getString(R.string.ring_title)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitDoseStatus(
        doseId: Long,
        status: DoseStatus,
    ) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            targetApp.container.repository
                .current()
                .doses
                .any { it.id == doseId && it.status == status }
        }
    }

    @Test
    fun ringScreenTakesDose() {
        val seeded = seedDue()
        val closed = AtomicBoolean(false)
        ring(doseId = seeded.dose.id, onClose = { closed.set(true) })
        awaitRingScreen()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.ring_title))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText("Aspirin").assertIsDisplayed()

        composeRule.onNodeWithText(targetApp.getString(R.string.notification_taken)).performClick()
        awaitDoseStatus(seeded.dose.id, DoseStatus.TAKEN)
        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }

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
    fun ringScreenSnoozesDose() {
        val seeded = seedDue()
        val closed = AtomicBoolean(false)
        ring(doseId = seeded.dose.id, onClose = { closed.set(true) })
        awaitRingScreen()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.notification_snooze, 10))
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            targetApp.container.repository
                .current()
                .doses
                .any { it.id == seeded.dose.id && it.snoozedUntil != null }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }

        runBlocking { targetApp.container.repository.refresh() }
        val dose =
            targetApp.container.repository
                .current()
                .doses
                .single()
        assertEquals(DoseStatus.PENDING, dose.status)
        assertNotNull(dose.snoozedUntil)
    }

    @Test
    fun ringScreenSkipsDose() {
        val seeded = seedDue()
        val closed = AtomicBoolean(false)
        ring(doseId = seeded.dose.id, onClose = { closed.set(true) })
        awaitRingScreen()

        composeRule.onNodeWithText(targetApp.getString(R.string.notification_skip)).performClick()
        awaitDoseStatus(seeded.dose.id, DoseStatus.SKIPPED)
        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }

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
    fun ringScreenHidesThePillNameWhenLocked() {
        val seeded = seedDue()
        val closed = AtomicBoolean(false)
        ring(doseId = seeded.dose.id, locked = true, onClose = { closed.set(true) })
        awaitRingScreen()

        composeRule.onNodeWithText(targetApp.getString(R.string.ring_locked_message)).assertIsDisplayed()
        composeRule.onNodeWithText("Aspirin").assertDoesNotExist()
        assertTrue(!closed.get())
    }

    @Test
    fun ringScreenClosesWhenDoseIsMissing() {
        val closed = AtomicBoolean(false)
        ring(doseId = Long.MAX_VALUE, onClose = { closed.set(true) })

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }

        composeRule.onNodeWithText(targetApp.getString(R.string.ring_empty)).assertIsDisplayed()
    }

    @Test
    fun ringReadFailureOffersRetryAndClose() {
        val source = FailingSnapshotReads()
        val closed = AtomicBoolean(false)
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RingRoute(
                        ids = listOf(1L),
                        locked = false,
                        sessionId = UUID.randomUUID().toString(),
                        snapshotReads = source,
                        settings = targetApp.container.settings.settings,
                        actions = targetApp.container.ringActions,
                        time = targetApp.container.time,
                        onClose = { closed.set(true) },
                    )
                }
            }
        }

        composeRule.onNodeWithText(targetApp.getString(R.string.ring_load_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_retry)).performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_close)).performClick()

        assertEquals(1, source.retries)
        assertTrue(closed.get())
    }

    @Test
    fun aStaleAppliedResultDoesNotCloseTheNextRing() {
        val seeded = seedDue()
        val runtime = GatedRingRuntime()
        val controller =
            RingActionController(
                runtime,
                DoseActionRunner(CoroutineScope(Dispatchers.Unconfined)),
            )
        val closed = AtomicBoolean(false)
        val visible = mutableStateOf(true)
        val session = mutableStateOf("ring-a")
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (visible.value) {
                        RingRoute(
                            ids = listOf(seeded.dose.id),
                            locked = false,
                            sessionId = session.value,
                            snapshotReads = targetApp.container.homeReads,
                            settings = targetApp.container.settings.settings,
                            actions = controller,
                            time = targetApp.container.time,
                            onClose = { closed.set(true) },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText(targetApp.getString(R.string.notification_taken)).performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.notification_taken)).assertIsNotEnabled()
        composeRule.runOnUiThread { visible.value = false }
        runtime.gate.complete(Unit)
        composeRule.runOnUiThread {
            session.value = "ring-b"
            visible.value = true
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithText(targetApp.getString(R.string.ring_title))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText(targetApp.getString(R.string.ring_title)).assertIsDisplayed()
        assertFalse(closed.get())
    }
}
