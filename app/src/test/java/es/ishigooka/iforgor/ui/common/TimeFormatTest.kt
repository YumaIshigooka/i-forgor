package es.ishigooka.iforgor.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import java.util.Locale

class TimeFormatTest {
    @Test
    fun `24 hour output ignores am pm`() {
        val format = TimeFormat(is24Hour = true, locale = Locale.US)

        assertEquals("13:05", format.format(LocalTime.of(13, 5)))
        assertEquals("00:30", format.format(LocalTime.of(0, 30)))
    }

    @Test
    fun `12 hour output uses the locale and am pm`() {
        val format = TimeFormat(is24Hour = false, locale = Locale.US)

        assertEquals("1:05 PM", format.format(LocalTime.of(13, 5)))
        assertEquals("12:30 AM", format.format(LocalTime.of(0, 30)))
    }
}
