package es.ishigooka.iforgor.ui.pills

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.UserAction
import es.ishigooka.iforgor.instrumented.FailingSnapshotReads
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.seedDose
import es.ishigooka.iforgor.instrumented.seedPill
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.read.SnapshotReads
import es.ishigooka.iforgor.ui.calendar.CALENDAR_MONTH_BODY_TAG
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.formatMonth
import es.ishigooka.iforgor.ui.common.timeFormat
import es.ishigooka.iforgor.ui.permissions.Permissions
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@RunWith(AndroidJUnit4::class)
class PillAgendaScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    // The agenda list, not the month pager nested inside it.
    private fun scrollTo(matcher: SemanticsMatcher) {
        composeRule
            .onNode(hasScrollAction() and !hasAnyAncestor(hasScrollAction()))
            .performScrollToNode(matcher)
    }

    private fun agenda(
        onEdit: (Long) -> Unit = {},
        source: SnapshotReads = targetApp.container.homeReads,
    ) {
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PillsScreen(
                        snapshotReads = source,
                        calendarReads = targetApp.container.homeReads,
                        actions = targetApp.container.doseActions,
                        permissions = Permissions(),
                        onRequestNotifications = {},
                        onRequestExactAlarms = {},
                        onRequestFullScreen = {},
                        onAdd = {},
                        onEdit = onEdit,
                        onSettings = {},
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

        val takenTime =
            timeFormat(targetApp).format(
                taken.dose.scheduledAt
                    .atZone(ZoneId.systemDefault())
                    .toLocalTime(),
            )
        scrollTo(hasText("Taken pill"))
        composeRule.onNodeWithText("Taken pill").assertIsDisplayed()
        scrollTo(hasText("Not due pill"))
        composeRule.onNodeWithText("Not due pill").assertIsDisplayed()
        scrollTo(hasText(targetApp.getString(R.string.pills_not_due_today)))
        composeRule.onNodeWithText(targetApp.getString(R.string.pills_not_due_today)).assertIsDisplayed()
        scrollTo(
            hasContentDescription(
                targetApp.getString(R.string.pills_taken_description, "Taken pill", takenTime),
            ),
        )
        composeRule
            .onNodeWithContentDescription(
                targetApp.getString(R.string.pills_taken_description, "Taken pill", takenTime),
            ).assertIsDisplayed()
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

        scrollTo(hasText(targetApp.getString(R.string.action_take)))
        composeRule.onNodeWithText(targetApp.getString(R.string.action_take)).assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { targetApp.container.repository.refresh() }
            targetApp.container.repository
                .current()
                .doses
                .single()
                .status == DoseStatus.TAKEN
        }

        val takenTime =
            timeFormat(targetApp).format(
                seeded.dose.scheduledAt
                    .atZone(ZoneId.systemDefault())
                    .toLocalTime(),
            )
        scrollTo(
            hasContentDescription(
                targetApp.getString(R.string.pills_taken_description, "Take pill", takenTime),
            ),
        )
        composeRule
            .onNodeWithContentDescription(
                targetApp.getString(R.string.pills_taken_description, "Take pill", takenTime),
            ).assertIsDisplayed()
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

        scrollTo(hasText("Edit pill"))
        composeRule.onNodeWithText("Edit pill").performClick()
        composeRule.runOnIdle { assertEquals(seeded.pillId, edited) }
    }

    @Test
    fun selectingPastDayConfirmsBeforeUpdatingHistory() {
        val yesterday = LocalDate.now().minusDays(1)
        val seeded =
            runBlocking {
                val seeded =
                    seedDose(
                        name = "Missed pill",
                        scheduledAt =
                            yesterday
                                .atTime(12, 0)
                                .atZone(ZoneId.systemDefault())
                                .toInstant(),
                    )
                targetApp.container.repository.markMissed(seeded.dose.id, Instant.now())
                targetApp.container.repository.refresh()
                seeded
            }
        agenda()

        scrollTo(hasText(formatMonth(YearMonth.now())))
        val dateText = formatDate(yesterday)
        val description =
            targetApp.getString(
                R.string.calendar_day_description,
                dateText,
                targetApp.getString(R.string.history_status_missed),
            )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithContentDescription(description)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        scrollTo(hasContentDescription(description))
        composeRule.onNodeWithContentDescription(description).performClick()

        scrollTo(hasText(dateText))
        composeRule.onNodeWithText(dateText).assertIsDisplayed()
        scrollTo(hasText("Missed pill"))
        composeRule.onNodeWithText("Missed pill").assertIsDisplayed()
        scrollTo(hasText(targetApp.getString(R.string.notification_taken_late)))
        composeRule
            .onNodeWithText(targetApp.getString(R.string.notification_taken_late))
            .performClick()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.calendar_confirm_title))
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(
                targetApp.getString(
                    R.string.calendar_confirm_take,
                    "Missed pill",
                    dateText,
                ),
            ).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_cancel)).performClick()

        runBlocking {
            targetApp.container.repository.refresh()
            assertEquals(
                DoseStatus.MISSED,
                targetApp.container.repository
                    .dose(seeded.dose.id)
                    ?.status,
            )
        }
    }

    @Test
    fun confirmingPastDayUpdatesHistoryAndReloadsMonth() {
        val yesterday = LocalDate.now().minusDays(1)
        val seeded =
            runBlocking {
                val seeded =
                    seedDose(
                        name = "Missed pill",
                        scheduledAt =
                            yesterday
                                .atTime(12, 0)
                                .atZone(ZoneId.systemDefault())
                                .toInstant(),
                    )
                targetApp.container.repository.markMissed(seeded.dose.id, Instant.now())
                targetApp.container.repository.refresh()
                seeded
            }
        agenda()

        scrollTo(hasText(formatMonth(YearMonth.now())))
        val dateText = formatDate(yesterday)
        val missedDescription =
            targetApp.getString(
                R.string.calendar_day_description,
                dateText,
                targetApp.getString(R.string.history_status_missed),
            )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithContentDescription(missedDescription)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        scrollTo(hasContentDescription(missedDescription))
        composeRule.onNodeWithContentDescription(missedDescription).performClick()

        scrollTo(hasText("Missed pill"))
        scrollTo(hasText(targetApp.getString(R.string.notification_taken_late)))
        composeRule
            .onNodeWithText(targetApp.getString(R.string.notification_taken_late))
            .performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.calendar_confirm_title)).assertIsDisplayed()
        composeRule
            .onAllNodesWithText(targetApp.getString(R.string.notification_taken_late))
            .onLast()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking {
                targetApp.container.repository.refresh()
                targetApp.container.repository
                    .dose(seeded.dose.id)
                    ?.status == DoseStatus.TAKEN
            }
        }

        scrollTo(hasText(formatMonth(YearMonth.from(yesterday))))
        val takenDescription =
            targetApp.getString(R.string.calendar_selected_day) +
                ". " +
                targetApp.getString(
                    R.string.calendar_day_description,
                    dateText,
                    targetApp.getString(R.string.history_status_taken),
                )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithContentDescription(takenDescription)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(takenDescription).assertIsDisplayed()
    }

    @Test
    fun flingingTheMonthBodyPagesBetweenMonths() {
        agenda()
        val thisMonth = YearMonth.now()

        scrollTo(hasTestTag(CALENDAR_MONTH_BODY_TAG))
        composeRule.onNodeWithText(formatMonth(thisMonth)).assertIsDisplayed()

        composeRule.onNodeWithTag(CALENDAR_MONTH_BODY_TAG).performTouchInput { swipeLeft() }
        composeRule.onNodeWithText(formatMonth(thisMonth.plusMonths(1))).assertIsDisplayed()

        composeRule.onNodeWithTag(CALENDAR_MONTH_BODY_TAG).performTouchInput { swipeRight() }
        composeRule.onNodeWithTag(CALENDAR_MONTH_BODY_TAG).performTouchInput { swipeRight() }
        composeRule.onNodeWithText(formatMonth(thisMonth.minusMonths(1))).assertIsDisplayed()
    }

    @Test
    fun slowDragSettlesOnTheMonthNearestTheCentre() {
        agenda()
        val thisMonth = YearMonth.now()
        scrollTo(hasTestTag(CALENDAR_MONTH_BODY_TAG))

        // Less than half a page, slowly: the current month stays nearest the centre.
        slowDrag(fractionOfWidth = -0.3f)
        composeRule.onNodeWithText(formatMonth(thisMonth)).assertIsDisplayed()

        // More than half a page, slowly: the next month is nearest the centre.
        slowDrag(fractionOfWidth = -0.7f)
        composeRule.onNodeWithText(formatMonth(thisMonth.plusMonths(1))).assertIsDisplayed()

        slowDrag(fractionOfWidth = 0.7f)
        composeRule.onNodeWithText(formatMonth(thisMonth)).assertIsDisplayed()
    }

    private fun slowDrag(fractionOfWidth: Float) {
        composeRule.onNodeWithTag(CALENDAR_MONTH_BODY_TAG).performTouchInput {
            val steps = 30
            val step = Offset(width * fractionOfWidth / steps, 0f)
            down(center)
            repeat(steps) { moveBy(step, delayMillis = 50) }
            // Hold still before lifting so the release carries no fling velocity.
            moveBy(Offset.Zero, delayMillis = 200)
            up()
        }
    }

    @Test
    fun failedFirstReadShowsTheGateInsteadOfTheEmptyState() {
        val source = FailingSnapshotReads()
        agenda(source = source)

        composeRule.onNodeWithText(targetApp.getString(R.string.pills_load_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.pills_empty_title)).assertDoesNotExist()
        composeRule.onNodeWithText(targetApp.getString(R.string.action_retry)).performClick()

        assertEquals(1, source.retries)
    }
}
