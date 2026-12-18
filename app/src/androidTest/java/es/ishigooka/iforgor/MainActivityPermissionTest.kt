package es.ishigooka.iforgor

import android.Manifest
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.rule.GrantPermissionRule
import es.ishigooka.iforgor.instrumented.InstrumentedAppTest
import es.ishigooka.iforgor.instrumented.targetApp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class MainActivityPermissionTest : InstrumentedAppTest() {
    @get:Rule
    val notificationPermission: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun grantedNotificationsLeaveNotificationRowOutOfGate() {
        assertTrue(NotificationManagerCompat.from(targetApp).areNotificationsEnabled())

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule
                    .onAllNodesWithText(targetApp.getString(R.string.app_name))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule
                .onNodeWithText(targetApp.getString(R.string.permission_notifications_title))
                .assertDoesNotExist()
            composeRule
                .onNodeWithText(targetApp.getString(R.string.permission_allow_notifications))
                .assertDoesNotExist()
        } finally {
            scenario.close()
        }
    }
}
