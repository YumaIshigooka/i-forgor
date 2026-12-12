package es.ishigooka.iforgor.ui.pills

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Locale-formatted date for the "next ring" label. */
fun formatDate(date: LocalDate): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)

/** Locale- and 24-hour-setting-aware time label, matching the time picker. */
@Composable
fun formatTime(time: LocalTime): String {
    val context = LocalContext.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val formatter =
        remember(is24Hour) {
            DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", Locale.getDefault())
        }
    return formatter.format(time)
}
