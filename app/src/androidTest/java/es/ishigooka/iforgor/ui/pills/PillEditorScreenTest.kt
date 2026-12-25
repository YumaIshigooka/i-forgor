package es.ishigooka.iforgor.ui.pills

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.alarm.PillWriteController
import es.ishigooka.iforgor.alarm.ScheduleWriter
import es.ishigooka.iforgor.alarm.WriteOutcome
import es.ishigooka.iforgor.data.PillEdit
import es.ishigooka.iforgor.data.SnapshotSource
import es.ishigooka.iforgor.instrumented.FailingSnapshotSource
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.seedPill
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class PillEditorScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun editor(
        pillId: Long? = null,
        snapshotSource: SnapshotSource = targetApp.container.repository,
        pillWrites: PillWriteController = targetApp.container.pillWrites,
        onClose: () -> Unit = {},
    ) {
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PillEditorScreen(
                        pillId = pillId,
                        snapshotSource = snapshotSource,
                        pillWrites = pillWrites,
                        onClose = onClose,
                    )
                }
            }
        }
    }

    @Test
    fun newPillExposesHeadingAndValidationErrors() {
        editor()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.editor_new_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        composeRule.onNodeWithText(targetApp.getString(R.string.action_save)).performScrollTo().performClick()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.error_name))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(targetApp.getString(R.string.field_active))
            .assertExists()
    }

    @Test
    fun newInactivePillSavesAndCloses() {
        val name = "Inactive test pill"
        val closed = AtomicBoolean(false)
        editor(onClose = { closed.set(true) })

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput(name)
        composeRule
            .onNodeWithContentDescription(targetApp.getString(R.string.field_active))
            .performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_save)).performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()
        val pill = current.pills.single()

        assertEquals(name, pill.name)
        assertFalse(pill.active)
        assertEquals(listOf(pill.id), current.rules.map { it.pillId })
    }

    @Test
    fun editScreenDeletesPillFromTheBottom() {
        val zone = ZoneId.systemDefault()
        val ruleTime = LocalTime.now(zone).truncatedTo(ChronoUnit.MINUTES).plusHours(2)
        val seeded = runBlocking { seedPill(name = "Delete me", ruleTime = ruleTime) }
        val closed = AtomicBoolean(false)
        editor(pillId = seeded.pillId, onClose = { closed.set(true) })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(targetApp.getString(R.string.action_delete)).performScrollTo().performClick()
        composeRule
            .onNodeWithText(targetApp.getString(R.string.pill_delete_title, "Delete me"))
            .assertIsDisplayed()
        composeRule.onAllNodesWithText(targetApp.getString(R.string.action_delete)).onLast().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()

        assertTrue(current.pills.isEmpty())
        assertTrue(current.rules.isEmpty())
    }

    @Test
    fun editScreenDeletesDoseHistoryWhenChosen() {
        val zone = ZoneId.systemDefault()
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val seeded = runBlocking { seedPill(name = "Delete history", ruleTime = now.atZone(zone).toLocalTime()) }
        runBlocking {
            val repository = targetApp.container.repository
            repository.refresh()
            val rule = repository.current().rules.single { it.pillId == seeded.pillId }
            val dose = requireNotNull(repository.ensureDose(rule, now, zone))
            repository.markTaken(dose.id, now)
        }
        val closed = AtomicBoolean(false)
        editor(pillId = seeded.pillId, onClose = { closed.set(true) })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(targetApp.getString(R.string.action_delete)).performScrollTo().performClick()
        composeRule
            .onNodeWithText(targetApp.getString(R.string.pill_delete_history))
            .performClick()
        composeRule.onAllNodesWithText(targetApp.getString(R.string.action_delete)).onLast().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()

        assertTrue(current.pills.isEmpty())
        assertTrue(current.doses.isEmpty())
    }

    @Test
    fun failedDeleteKeepsTheChosenHistoryFlag() {
        val zone = ZoneId.systemDefault()
        val ruleTime = LocalTime.now(zone).truncatedTo(ChronoUnit.MINUTES).plusHours(2)
        val seeded = runBlocking { seedPill(name = "Retry delete", ruleTime = ruleTime) }
        val closed = AtomicBoolean(false)
        val writes =
            PillWriteController(
                writer =
                    object : ScheduleWriter {
                        override suspend fun savePill(edit: PillEdit): WriteOutcome =
                            WriteOutcome.Failed(IllegalStateException("save failed"))

                        override suspend fun deletePill(
                            pillId: Long,
                            deleteHistory: Boolean,
                        ): WriteOutcome = WriteOutcome.Failed(IllegalStateException("delete failed"))
                    },
                scope = CoroutineScope(Dispatchers.Unconfined),
            )
        editor(pillId = seeded.pillId, pillWrites = writes, onClose = { closed.set(true) })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(targetApp.getString(R.string.action_delete)).performScrollTo().performClick()
        composeRule
            .onNodeWithText(targetApp.getString(R.string.pill_delete_history))
            .performClick()
        composeRule.onAllNodesWithText(targetApp.getString(R.string.action_delete)).onLast().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithText(targetApp.getString(R.string.error_delete))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        assertFalse(closed.get())

        composeRule.onNodeWithText(targetApp.getString(R.string.action_delete)).performScrollTo().performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.pill_delete_history)).assertIsOn()
    }

    @Test
    fun editingPillKeepsRuleAndClosesOnSave() {
        val zone = ZoneId.systemDefault()
        val ruleTime = LocalTime.now(zone).truncatedTo(ChronoUnit.MINUTES).plusHours(2)
        val seeded = runBlocking { seedPill(name = "Aspirin", ruleTime = ruleTime) }
        val closed = AtomicBoolean(false)
        editor(pillId = seeded.pillId, onClose = { closed.set(true) })

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(hasSetTextAction())[0].assertTextContains("Aspirin")
        composeRule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Aspirin 500")
        composeRule.onNodeWithText(targetApp.getString(R.string.action_save)).performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()

        assertEquals("Aspirin 500", current.pills.single().name)
        assertEquals(ruleTime, current.rules.single().defaultTime)
    }

    @Test
    fun failedReadOffersRetryAndBack() {
        val source = FailingSnapshotSource()
        val closed = AtomicBoolean(false)
        editor(snapshotSource = source, onClose = { closed.set(true) })

        composeRule.onNodeWithText(targetApp.getString(R.string.editor_load_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_retry)).performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_back)).performClick()

        assertEquals(1, source.retries)
        assertTrue(closed.get())
    }
}
