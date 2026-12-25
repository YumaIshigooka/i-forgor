package es.ishigooka.iforgor.ui.ring

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.data.Snapshot
import es.ishigooka.iforgor.data.SnapshotReadState
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.SeededDose
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class RingScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class FailingSource : SnapshotSource {
        private val snapshots = MutableStateFlow(Snapshot())
        private val states = MutableStateFlow(SnapshotReadState.Failed)
        var retries = 0

        override val snapshot: StateFlow<Snapshot> = snapshots

        override val readState: StateFlow<SnapshotReadState> = states

        override fun current(): Snapshot = snapshots.value

        override suspend fun refresh() = Unit

        override fun refreshDisplay() =
            CoroutineScope(Dispatchers.Unconfined).launch {
                retries++
            }
    }

    private fun seedDue(): SeededDose =
        runBlocking {
            seedDose(name = "Aspirin", scheduledAt = Instant.now().minusSeconds(60))
        }

    private fun ring(
        doseId: Long,
        locked: Boolean = false,
        onClose: () -> Unit = {},
    ) {
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RingRoute(
                        ids = listOf(doseId),
                        locked = locked,
                        snapshotSource = targetApp.container.repository,
                        settings = targetApp.container.settings.settings,
                        actions = targetApp.container.runtime,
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
        val source = FailingSource()
        val closed = AtomicBoolean(false)
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RingRoute(
                        ids = listOf(1L),
                        locked = false,
                        snapshotSource = source,
                        settings = targetApp.container.settings.settings,
                        actions = targetApp.container.runtime,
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
}
