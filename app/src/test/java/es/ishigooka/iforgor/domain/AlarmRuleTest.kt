package es.ishigooka.iforgor.domain

import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class AlarmRuleTest {

    @Test
    fun `P26 rule times must be minute precision`() {
        assertThrows(IllegalArgumentException::class.java) {
            AlarmRule(defaultTime = LocalTime.of(8, 0, 30))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AlarmRule(
                overrides = mapOf(DayOfWeek.MONDAY to LocalTime.of(8, 0, 0, 1)),
            )
        }
    }
}
