package es.ishigooka.iforgor.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import es.ishigooka.iforgor.R
import es.ishigooka.iforgor.ui.common.LocalDatePickerDialog
import es.ishigooka.iforgor.ui.common.formatDate
import es.ishigooka.iforgor.ui.common.formatDay
import es.ishigooka.iforgor.ui.common.formatMonth
import es.ishigooka.iforgor.ui.history.DayState
import es.ishigooka.iforgor.ui.history.dayStateLabel
import java.time.LocalDate
import java.time.YearMonth

/**
 * The month calendar at the top of the main screen.
 *
 * The header stays usable while the month loads; the body distinguishes
 * loading, failure and loaded data.
 */
@Composable
fun CalendarSection(
    grid: CalendarGrid,
    month: CalendarMonth?,
    failed: Boolean,
    selectedDate: LocalDate,
    today: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDatePicker by remember { mutableStateOf(false) }
    val stateLabels = DayState.entries.associateWith { dayStateLabel(it) }
    val colors =
        CalendarColors(
            taken = MaterialTheme.colorScheme.primary,
            missed = MaterialTheme.colorScheme.error,
            skipped = MaterialTheme.colorScheme.outline,
            planned = MaterialTheme.colorScheme.secondary,
        )

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CalendarHeader(
                month = grid.month,
                onPreviousMonth = onPreviousMonth,
                onNextMonth = onNextMonth,
                onPickMonth = { showDatePicker = true },
            )
            when {
                failed -> CalendarLoadFailure(onRetry = onRetry)
                month == null -> CalendarLoading()
                else -> {
                    WeekdayHeader(grid)
                    MonthGrid(
                        month = month,
                        selectedDate = selectedDate,
                        today = today,
                        stateLabels = stateLabels,
                        colors = colors,
                        onSelectDate = onSelectDate,
                    )
                    if (month.weeks.any { week -> week.any { it.hasDoses } }) {
                        CalendarLegend(colors)
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        LocalDatePickerDialog(
            initial = selectedDate,
            onConfirm = onSelectDate,
            onDismiss = { showDatePicker = false },
        )
    }
}

@Composable
private fun CalendarHeader(
    month: YearMonth,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onPickMonth: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val previousLabel = stringResource(R.string.calendar_previous_month)
        IconButton(onClick = onPreviousMonth) {
            Text(
                text = "‹",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.clearAndSetSemantics { contentDescription = previousLabel },
            )
        }
        TextButton(
            onClick = onPickMonth,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = formatMonth(month),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        val nextLabel = stringResource(R.string.calendar_next_month)
        IconButton(onClick = onNextMonth) {
            Text(
                text = "›",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.clearAndSetSemantics { contentDescription = nextLabel },
            )
        }
    }
}

@Composable
private fun CalendarLoading() {
    val label = stringResource(R.string.calendar_loading)
    Box(
        modifier = Modifier.fillMaxWidth().height(160.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun CalendarLoadFailure(onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.calendar_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) {
            Text(stringResource(R.string.action_retry))
        }
    }
}

@Composable
private fun WeekdayHeader(grid: CalendarGrid) {
    Row(modifier = Modifier.fillMaxWidth()) {
        grid.weekdays.forEach { day ->
            Text(
                text = formatDay(day),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun MonthGrid(
    month: CalendarMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    stateLabels: Map<DayState, String>,
    colors: CalendarColors,
    onSelectDate: (LocalDate) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        month.weeks.forEach { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    CalendarDayCell(
                        day = day,
                        selected = day.date == selectedDate,
                        today = day.date == today,
                        description = dayDescription(day, stateLabels),
                        colors = colors,
                        onSelect = { onSelectDate(day.date) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun dayDescription(
    day: CalendarDay,
    stateLabels: Map<DayState, String>,
): String {
    val date = formatDate(day.date)
    if (day.states.isEmpty()) {
        return stringResource(R.string.calendar_day_no_doses, date)
    }
    val states = day.states.joinToString(", ") { stateLabels.getValue(it) }
    return stringResource(R.string.calendar_day_description, date, states)
}

@Composable
private fun CalendarDayCell(
    day: CalendarDay,
    selected: Boolean,
    today: Boolean,
    description: String,
    colors: CalendarColors,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val contentColor =
        when {
            selected -> MaterialTheme.colorScheme.onPrimaryContainer
            day.inMonth -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        }
    val border =
        if (today && !selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        }

    Box(
        modifier =
            modifier
                .height(44.dp)
                .padding(2.dp)
                .clip(shape)
                .background(container)
                .then(if (border != null) Modifier.border(border, shape) else Modifier)
                .clickable(role = Role.Button, onClick = onSelect)
                .semantics { contentDescription = description },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = day.date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
            if (day.states.isNotEmpty()) {
                Spacer(modifier = Modifier.height(2.dp))
                DetailDots(
                    states = day.states,
                    colors = colors,
                    overflowColor = contentColor,
                )
            }
        }
    }
}

@Composable
private fun DetailDots(
    states: List<DayState>,
    colors: CalendarColors,
    overflowColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        states.take(MAX_DAY_DOTS).forEach { state ->
            Box(
                modifier =
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.forState(state)),
            )
        }
        if (states.size > MAX_DAY_DOTS) {
            Text(
                text = "+${states.size - MAX_DAY_DOTS}",
                style = MaterialTheme.typography.labelSmall,
                color = overflowColor,
            )
        }
    }
}

@Composable
private fun CalendarLegend(colors: CalendarColors) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        LegendItem(colors.taken, stringResource(R.string.history_status_taken))
        LegendItem(colors.missed, stringResource(R.string.history_status_missed))
        LegendItem(colors.skipped, stringResource(R.string.history_status_skipped))
        LegendItem(colors.planned, stringResource(R.string.calendar_legend_scheduled))
    }
}

@Composable
private fun LegendItem(
    color: Color,
    label: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private data class CalendarColors(
    val taken: Color,
    val missed: Color,
    val skipped: Color,
    val planned: Color,
) {
    fun forState(state: DayState): Color =
        when (state) {
            DayState.TAKEN -> taken
            DayState.MISSED -> missed
            DayState.SKIPPED -> skipped
            DayState.UPCOMING, DayState.PENDING, DayState.SNOOZED -> planned
        }
}

private const val MAX_DAY_DOTS = 3
