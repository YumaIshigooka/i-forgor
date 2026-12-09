package es.ishigooka.iforgor.alarm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class NotificationCenterTest {
    @Test
    fun `per-dose missed actions use distinct request codes`() {
        val center = NotificationCenter(ApplicationProvider.getApplicationContext<Context>())

        assertNotEquals(
            center.missedActionRequest(doseId = 1, action = 0),
            center.missedActionRequest(doseId = 2, action = 0),
        )
        assertNotEquals(
            center.missedActionRequest(doseId = 1, action = 0),
            center.missedActionRequest(doseId = 1, action = 1),
        )
    }
}
