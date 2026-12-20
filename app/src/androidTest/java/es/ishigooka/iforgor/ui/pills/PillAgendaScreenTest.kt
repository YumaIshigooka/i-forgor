package es.ishigooka.iforgor.ui.pills

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.seedPill
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.history.HistoryScreen
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@RunWith(AndroidJUnit4::class)
class PillAgendaScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun agenda(onEdit: (Long) -> Unit = {}) {
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PillsScreen(
                        repository = targetApp.container.repository,
                        actions = targetApp.container.doseActions,
                        permissions = Permissions(),
                        onRequestNotifications = {},
                        onRequestExactAlarms = {},
                        onRequestFullScreen = {},
                        onAdd = {},
                        onEdit = onEdit,
                        onSettings = {},
                        onHistory = {},
                    )
                }
            }
        }
    }

    @Test
    fun agendaShowsTakenOccurrenceAndPausedPillBelowTheDivider() {
        val taken =
            runBlocking {
                val seeded = seedDose(name = "Taken pill", scheduledAt = Instant.now().truncatedTo(ChronoUnit.MINUTES))
                targetApp.container.runtime.onAction(UserAction.TAKEN, longArrayOf(seeded.dose.id))
                seeded
            }
        runBlocking {
            seedPill(
                name = "Not due pill",
                ruleTime = LocalTime.now(ZoneId.systemDefault()).truncatedTo(ChronoUnit.MINUTES).plusHours(2),
                active = false,
            )
            targetApp.container.repository.refresh()
        }
        agenda()

        composeRule.onNodeWithText("Taken pill").assertIsDisplayed()
        composeRule.onNodeWithText("Not due pill").assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.pills_not_due_today)).assertIsDisplayed()
        composeRule.onAllNodesWithText(targetApp.getString(R.string.notification_taken)).onFirst().assertIsDisplayed()
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()
        check(current.doses.single { it.id == taken.dose.id }.status == DoseStatus.TAKEN)
    }

    @Test
    fun takingAnOccurrenceFromTheAgendaUpdatesIt() {
        val seeded =
            runBlocking {
                seedDose(name = "Take pill", scheduledAt = Instant.now().truncatedTo(ChronoUnit.MINUTES))
            }
        agenda()

        composeRule.onNodeWithText(targetApp.getString(R.string.action_take)).assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { targetApp.container.repository.refresh() }
            targetApp.container.repository
                .current()
                .doses
                .single()
                .status == DoseStatus.TAKEN
        }

        composeRule.onAllNodesWithText(targetApp.getString(R.string.notification_taken)).onFirst().assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_take)).assertDoesNotExist()
        runBlocking { targetApp.container.repository.refresh() }
        val current = targetApp.container.repository.current()
        check(current.doses.single { it.id == seeded.dose.id }.status == DoseStatus.TAKEN)
    }

    @Test
    fun tappingAnAgendaRowInvokesEdit() {
        val seeded =
            runBlocking {
                seedDose(name = "Edit pill", scheduledAt = Instant.now().truncatedTo(ChronoUnit.MINUTES))
            }
        var edited: Long? = null
        agenda(onEdit = { edited = it })

        composeRule.onNodeWithText("Edit pill").performClick()
        composeRule.runOnIdle { assertEquals(seeded.pillId, edited) }
    }

    @Test
    fun aSnoozedRowReadsTheSameOnAgendaAndHistory() {
        val seeded =
            runBlocking {
                seedDose(name = "Snooze pill", scheduledAt = Instant.now().truncatedTo(ChronoUnit.MINUTES))
            }
        runBlocking {
            targetApp.container.repository.snooze(
                doseId = seeded.dose.id,
                until = Instant.now().plus(10, ChronoUnit.MINUTES),
                auto = false,
            )
        }
        val showHistory = mutableStateOf(false)
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showHistory.value) {
                        HistoryScreen(
                            repository = targetApp.container.repository,
                            actions = targetApp.container.doseActions,
                            onClose = {},
                        )
                    } else {
                        PillsScreen(
                            repository = targetApp.container.repository,
                            actions = targetApp.container.doseActions,
                            permissions = Permissions(),
                            onRequestNotifications = {},
                            onRequestExactAlarms = {},
                            onRequestFullScreen = {},
                            onAdd = {},
                            onEdit = {},
                            onSettings = {},
                            onHistory = {},
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Snooze pill").assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.history_status_snoozed)).assertIsDisplayed()

        composeRule.runOnIdle { showHistory.value = true }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Snooze pill").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(targetApp.getString(R.string.history_status_snoozed)).assertIsDisplayed()
    }
}
