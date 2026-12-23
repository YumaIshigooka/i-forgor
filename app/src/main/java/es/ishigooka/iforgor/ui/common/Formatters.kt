package es.ishigooka.iforgor.ui.common

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * The one time-format decision: 12/24-hour plus a locale.
 *
 * Pure and explicit so the picker, the rows and the summary cannot disagree;
 * the screen supplies the device setting through [rememberTimeFormat].
 */
class TimeFormat(
    val is24Hour: Boolean,
    val locale: Locale = Locale.getDefault(),
) {
    private val formatter = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale)

    fun format(time: LocalTime): String = formatter.format(time)
}

/** Non-composable access to the same setting for widgets and other non-UI code. */
fun timeFormat(context: Context): TimeFormat = TimeFormat(DateFormat.is24HourFormat(context))

@Composable
fun rememberTimeFormat(): TimeFormat {
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    return remember(is24Hour) { TimeFormat(is24Hour) }
}

fun formatDate(
    date: LocalDate,
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)

fun formatMonth(
    month: YearMonth,
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month)

fun formatDay(
    day: DayOfWeek,
    locale: Locale = Locale.getDefault(),
): String = day.getDisplayName(TextStyle.SHORT, locale)
