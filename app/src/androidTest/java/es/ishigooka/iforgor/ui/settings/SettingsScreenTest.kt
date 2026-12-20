package es.ishigooka.iforgor.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun settings(
        onClose: () -> Unit = {},
        onBackup: () -> Unit = {},
    ) {
        val initial = targetApp.container.settings.settings.value
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SettingsScreen(
                        initial = initial,
                        writes = targetApp.container.settingsWrites,
                        onClose = onClose,
                        onBackup = onBackup,
                    )
                }
            }
        }
    }

    @Test
    fun settingsExposeHeadingsAndSliderState() {
        settings()

        composeRule
            .onNodeWithText(targetApp.getString(R.string.settings_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule
            .onNodeWithText(targetApp.getString(R.string.settings_backup_title))
            .performScrollTo()
            .assertIsDisplayed()

        val sliders =
            listOf(
                targetApp.getString(R.string.settings_grace_title) to
                    targetApp.getString(R.string.settings_minutes, 60),
                targetApp.getString(R.string.settings_ring_title) to
                    targetApp.getString(R.string.settings_minutes, 15),
                targetApp.getString(R.string.settings_snooze_title) to
                    targetApp.getString(R.string.settings_minutes, 10),
                targetApp.getString(R.string.settings_auto_base_title) to
                    targetApp.getString(R.string.settings_minutes, 10),
                targetApp.getString(R.string.settings_auto_max_title) to
                    targetApp.resources.getQuantityString(R.plurals.settings_snoozes, 4, 4),
                targetApp.getString(R.string.settings_widget_max_title) to
                    targetApp.resources.getQuantityString(R.plurals.settings_widget_items, 2, 2),
            )
        sliders.forEach { (title, value) ->
            composeRule
                .onNodeWithContentDescription(title)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value))
        }
    }

    @Test
    fun changingSliderAndSavingPersistsAndCloses() {
        val closed = AtomicBoolean(false)
        settings(onClose = { closed.set(true) })

        composeRule
            .onNodeWithContentDescription(targetApp.getString(R.string.settings_grace_title))
            .performSemanticsAction(SemanticsActions.SetProgress) { action ->
                check(action(75f))
            }
        composeRule
            .onNodeWithContentDescription(targetApp.getString(R.string.settings_grace_title))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    targetApp.getString(R.string.settings_minutes, 75),
                ),
            )
        composeRule.onNodeWithText(targetApp.getString(R.string.action_save)).performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { closed.get() }
        assertEquals(75, targetApp.container.settings.settings.value.graceMinutes)
    }

    @Test
    fun backupActionNavigatesFromSettings() {
        val opened = AtomicBoolean(false)
        settings(onBackup = { opened.set(true) })

        composeRule
            .onNodeWithText(targetApp.getString(R.string.settings_backup_action))
            .performScrollTo()
            .performClick()

        assertTrue(opened.get())
    }
}
