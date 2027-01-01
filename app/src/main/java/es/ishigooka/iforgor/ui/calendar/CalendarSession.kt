package es.ishigooka.iforgor.ui.calendar

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseTarget
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.read.CalendarReads
import es.ishigooka.iforgor.ui.history.DayIndex
import es.ishigooka.iforgor.ui.history.DayRow
import es.ishigooka.iforgor.ui.history.dayRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** One clock read, with the zone that decides the local day. */
data class CalendarTime(
    val now: Instant,
    val zone: ZoneId,
) {
    val today: LocalDate
        get() = now.atZone(zone).toLocalDate()
}

/** The navigation state saved across recreation; the loaded month is not saved. */
data class CalendarSelection(
    val selectedDate: LocalDate,
    val visibleMonth: YearMonth,
    val followToday: Boolean,
)

/** A selected-day row and the pill from the same range read. */
data class CalendarDayRow(
    val row: DayRow,
    val pill: Pill?,
)

/** What the selected day below the calendar should render. */
sealed interface SelectedDayState {
    /** Today's agenda stays snapshot-backed so its actions update immediately. */
    data object Today : SelectedDayState

    data object Loading : SelectedDayState

    data object Failed : SelectedDayState

    data class Loaded(
        val rows: List<CalendarDayRow>,
    ) : SelectedDayState
}

/** The non-today action waiting for confirmation in the screen's dialog. */
data class PendingCalendarAction(
    val date: LocalDate,
    val row: DayRow,
    val action: DoseAction,
)

data class CalendarSessionState(
    val grid: CalendarGrid,
    val month: CalendarMonth?,
    val monthFailed: Boolean,
    val selectedDate: LocalDate,
    val today: LocalDate,
    val selectedDay: SelectedDayState,
    val pendingAction: PendingCalendarAction?,
) {
    val selectedIsToday: Boolean
        get() = selectedDate == today
}

/**
 * The month calendar's state machine.
 *
 * It owns selection, month navigation, the on-demand read, write-generation
 * invalidation, midnight/Today rollover and the non-today confirmation policy.
 * The screen only forwards user events and renders [state]; [CalendarSection]
 * renders the grid from the same state.
 *
 * The future day and today agenda read models stay authoritative for which
 * rows exist and which actions are offered. This module does not reinterpret
 * them; it only composes them with the selected date.
 */
class CalendarSession(
    private val source: CalendarReads,
    private val scope: CoroutineScope,
    private val locale: Locale,
    initialTime: CalendarTime,
    initialSelection: CalendarSelection =
        CalendarSelection(
            selectedDate = initialTime.today,
            visibleMonth = YearMonth.from(initialTime.today),
            followToday = true,
        ),
    private val performAction: (DoseAction, DoseTarget) -> Unit,
) {
    private val time = MutableStateFlow(initialTime)
    private val selectedDate =
        MutableStateFlow(
            if (initialSelection.followToday) initialTime.today else initialSelection.selectedDate,
        )
    private val visibleMonth =
        MutableStateFlow(
            if (initialSelection.followToday) {
                YearMonth.from(initialTime.today)
            } else {
                initialSelection.visibleMonth
            },
        )
    private var followToday = initialSelection.followToday
    private val monthLoad = MutableStateFlow<MonthLoad>(MonthLoad.Loading)
    private val pendingAction = MutableStateFlow<PendingCalendarAction?>(null)
    private val retry = MutableStateFlow(0)

    /** The navigation state to preserve across recreation. */
    val selection: CalendarSelection
        get() = CalendarSelection(selectedDate.value, visibleMonth.value, followToday)

    val state: StateFlow<CalendarSessionState> =
        combine(
            visibleMonth,
            monthLoad,
            selectedDate,
            time,
            pendingAction,
        ) { month, load, selected, currentTime, pending ->
            stateOf(month, load, selected, currentTime, pending)
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue =
                stateOf(
                    visibleMonth = visibleMonth.value,
                    load = monthLoad.value,
                    selectedDate = selectedDate.value,
                    time = time.value,
                    pendingAction = pendingAction.value,
                ),
        )

    init {
        scope.launch {
            combine(
                visibleMonth,
                source.generation,
                retry,
                time.map { it.zone }.distinctUntilChanged(),
            ) { month, _, _, zone -> MonthRequest(month, zone) }
                .collectLatest { request -> loadMonth(request) }
        }
    }

    /**
     * Applies a wall-clock tick. Only a local-day change can move the
     * selection; every tick still refreshes the rendered day states.
     */
    fun onTime(newTime: CalendarTime) {
        val previousToday = time.value.today
        time.value = newTime
        if (followToday && newTime.today != previousToday) {
            selectedDate.value = newTime.today
            visibleMonth.value = YearMonth.from(newTime.today)
            pendingAction.value = null
        }
    }

    fun selectDate(date: LocalDate) {
        selectedDate.value = date
        visibleMonth.value = YearMonth.from(date)
        followToday = date == time.value.today
        pendingAction.value = null
    }

    fun goToToday() {
        selectedDate.value = time.value.today
        visibleMonth.value = YearMonth.from(time.value.today)
        followToday = true
        pendingAction.value = null
    }

    fun previousMonth() = goToMonth(visibleMonth.value.minusMonths(1))

    /**
     * Shows [month], as a settled month swipe does. Showing the month that is
     * already visible changes nothing, so a pending confirmation survives.
     */
    fun showMonth(month: YearMonth) {
        if (month != visibleMonth.value) goToMonth(month)
    }

    fun nextMonth() = goToMonth(visibleMonth.value.plusMonths(1))

    fun retry() {
        retry.update { it + 1 }
    }

    /** Today runs immediately; every other day asks the screen to confirm first. */
    fun requestAction(
        row: DayRow,
        action: DoseAction,
    ) {
        val date = selectedDate.value
        if (date == time.value.today) {
            performAction(action, row.target)
        } else {
            pendingAction.value = PendingCalendarAction(date, row, action)
        }
    }

    fun confirmAction() {
        val pending = pendingAction.value ?: return
        pendingAction.value = null
        if (pending.date == selectedDate.value) {
            performAction(pending.action, pending.row.target)
        }
    }

    fun dismissAction() {
        pendingAction.value = null
    }

    private fun goToMonth(month: YearMonth) {
        visibleMonth.value = month
        val dates = calendarGrid(month, locale).dates
        if (selectedDate.value !in dates) {
            selectedDate.value =
                if (month == YearMonth.from(time.value.today)) time.value.today else month.atDay(1)
        }
        followToday = selectedDate.value == time.value.today
        pendingAction.value = null
    }

    private suspend fun loadMonth(request: MonthRequest) {
        val current = monthLoad.value
        if (
            current !is MonthLoad.Loaded ||
            current.month != request.month ||
            current.zone != request.zone
        ) {
            monthLoad.value = MonthLoad.Loading
        }
        monthLoad.value =
            try {
                val grid = calendarGrid(request.month, locale)
                val range = source.dayRange(grid.start, grid.end)
                currentCoroutineContext().ensureActive()
                if (visibleMonth.value != request.month || time.value.zone != request.zone) return
                val pillsById = range.pills.associateBy { it.id }
                MonthLoad.Loaded(
                    month = request.month,
                    zone = request.zone,
                    index = DayIndex(range.doses, pillsById, range.rules, request.zone),
                    pillsById = pillsById,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (visibleMonth.value == request.month && time.value.zone == request.zone) {
                    MonthLoad.Failed(request.month, request.zone)
                } else {
                    MonthLoad.Loading
                }
            }
    }

    private fun stateOf(
        visibleMonth: YearMonth,
        load: MonthLoad,
        selectedDate: LocalDate,
        time: CalendarTime,
        pendingAction: PendingCalendarAction?,
    ): CalendarSessionState {
        val grid = calendarGrid(visibleMonth, locale)
        val loaded =
            (load as? MonthLoad.Loaded)?.takeIf {
                it.month == visibleMonth && it.zone == time.zone
            }
        val month = loaded?.let { calendarMonth(grid, it.index, time.today, time.now) }
        val monthFailed =
            (load as? MonthLoad.Failed)?.let {
                it.month == visibleMonth && it.zone == time.zone
            } == true
        val selectedDay =
            when {
                selectedDate == time.today -> SelectedDayState.Today
                loaded != null ->
                    SelectedDayState.Loaded(
                        dayRows(loaded.index, selectedDate, time.today, time.now).map { row ->
                            CalendarDayRow(row, loaded.pillsById[row.pillId])
                        },
                    )

                monthFailed -> SelectedDayState.Failed
                else -> SelectedDayState.Loading
            }
        return CalendarSessionState(
            grid = grid,
            month = month,
            monthFailed = monthFailed,
            selectedDate = selectedDate,
            today = time.today,
            selectedDay = selectedDay,
            pendingAction = pendingAction,
        )
    }

    private sealed interface MonthLoad {
        data object Loading : MonthLoad

        data class Failed(
            val month: YearMonth,
            val zone: ZoneId,
        ) : MonthLoad

        data class Loaded(
            val month: YearMonth,
            val zone: ZoneId,
            val index: DayIndex,
            val pillsById: Map<Long, Pill>,
        ) : MonthLoad
    }

    private data class MonthRequest(
        val month: YearMonth,
        val zone: ZoneId,
    )
}

/**
 * Saves only navigation. The month is re-read on restore, and a pending
 * confirmation dialog is intentionally not restored.
 */
fun calendarSessionSaver(
    source: CalendarReads,
    scope: CoroutineScope,
    locale: Locale,
    initialTime: () -> CalendarTime,
    performAction: (DoseAction, DoseTarget) -> Unit,
): Saver<CalendarSession, Any> =
    listSaver(
        save = { session ->
            val selection = session.selection
            listOf(
                selection.selectedDate.toEpochDay(),
                selection.visibleMonth.year,
                selection.visibleMonth.monthValue,
                selection.followToday,
            )
        },
        restore = { saved ->
            CalendarSession(
                source = source,
                scope = scope,
                locale = locale,
                initialTime = initialTime(),
                initialSelection =
                    CalendarSelection(
                        selectedDate = LocalDate.ofEpochDay(saved[0] as Long),
                        visibleMonth = YearMonth.of(saved[1] as Int, saved[2] as Int),
                        followToday = saved[3] as Boolean,
                    ),
                performAction = performAction,
            )
        },
    )
