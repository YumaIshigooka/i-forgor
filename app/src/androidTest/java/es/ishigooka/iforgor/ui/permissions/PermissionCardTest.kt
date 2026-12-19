package es.ishigooka.iforgor.ui.permissions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.targetApp
import es.ishigooka.iforgor.ui.theme.IForgorTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class PermissionCardTest : InstrumentedAppTest() {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun permissionCardOffersOnlyMissingCapabilities() {
        val notifications = AtomicBoolean(false)
        val fullScreen = AtomicBoolean(false)
        composeRule.setContent {
            IForgorTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PermissionCard(
                        permissions =
                            Permissions(
                                notifications = false,
                                exactAlarms = true,
                                fullScreen = false,
                            ),
                        onNotifications = { notifications.set(true) },
                        onExactAlarms = {},
                        onFullScreen = { fullScreen.set(true) },
                    )
                }
            }
        }

        composeRule
            .onNodeWithText(targetApp.getString(R.string.permission_title))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        composeRule.onNodeWithText(targetApp.getString(R.string.permission_notifications_title)).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.permission_full_screen_title)).assertIsDisplayed()
        composeRule.onNodeWithText(targetApp.getString(R.string.permission_exact_title)).assertDoesNotExist()
        composeRule.onNodeWithText(targetApp.getString(R.string.permission_allow_exact)).assertDoesNotExist()

        composeRule.onNodeWithText(targetApp.getString(R.string.permission_allow_notifications)).performClick()
        composeRule.onNodeWithText(targetApp.getString(R.string.permission_allow_full_screen)).performClick()

        assertTrue(notifications.get())
        assertTrue(fullScreen.get())
    }
}
