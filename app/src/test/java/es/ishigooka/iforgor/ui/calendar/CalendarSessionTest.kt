package es.ishigooka.iforgor.ui.calendar

import es.ishigooka.iforgor.alarm.DoseAction
import es.ishigooka.iforgor.alarm.DoseTarget
import es.ishigooka.iforgor.domain.AlarmRule
import es.ishigooka.iforgor.domain.Dose
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.read.CalendarReads
import es.ishigooka.iforgor.read.DayRange
import es.ishigooka.iforgor.ui.history.DayState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

class CalendarSessionTest {
    private class FakeSource(
        var range: DayRange = DayRange(emptyList(), emptyList(), emptyList()),
    ) : CalendarReads {
        override val generation = MutableStateFlow(0L)
        var reads = 0

        override suspend fun dayRange(
            from: LocalDate,
            to: LocalDate,
        ): DayRange {
            reads++
            return range
        }
    }

    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = Instant.parse("2026-12-10T06:45:00Z") // 07:45 Madrid, Thursday
    private val today: LocalDate = now.atZone(zone).toLocalDate()
    private val yesterday: LocalDate = today.minusDays(1)
    private val pill = Pill(id = 1L, name = "Aspirin")
    private val rule = AlarmRule(id = 1L, pillId = 1L, defaultTime = LocalTime.of(8, 0))
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun missedDose(date: LocalDate = yesterday) =
        Dose(
            id = 9L,
            ruleId = rule.id,
            pillId = pill.id,
            localDate = date,
            scheduledAt = date.atTime(8, 0).atZone(zone).toInstant(),
            status = DoseStatus.MISSED,
        )

    private fun rangeWith(dose: Dose) =
        DayRange(
            doses = listOf(dose),
            pills = listOf(pill),
            rules = listOf(rule),
        )

    private fun newSession(
        source: CalendarReads,
        performAction: (DoseAction, DoseTarget) -> Unit = { _, _ -> },
    ) = CalendarSession(
        source = source,
        scope = scope,
        locale = Locale.US,
        initialTime = CalendarTime(now, zone),
        performAction = performAction,
    )

    private suspend fun CalendarSession.await(predicate: (CalendarSessionState) -> Boolean): CalendarSessionState =
        withTimeout(2_000) { state.first(predicate) }

    @Test
    fun `month navigation keeps selection in the grid and falls back to today`() =
        runBlocking {
            val session = newSession(FakeSource())
            session.await { it.month != null }

            session.nextMonth()
            assertEquals(YearMonth.of(2027, 1), session.selection.visibleMonth)
            assertEquals(LocalDate.of(2027, 1, 1), session.selection.selectedDate)

            session.nextMonth()
            assertEquals(YearMonth.of(2027, 2), session.selection.visibleMonth)
            assertEquals(LocalDate.of(2027, 2, 1), session.selection.selectedDate)

            session.previousMonth()
            assertEquals(YearMonth.of(2027, 1), session.selection.visibleMonth)
            assertEquals(LocalDate.of(2027, 2, 1), session.selection.selectedDate)

            session.previousMonth()
            assertEquals(YearMonth.of(2026, 12), session.selection.visibleMonth)
            assertEquals(today, session.selection.selectedDate)
        }

    @Test
    fun `midnight moves a followed selection but not a browsed day`() =
        runBlocking {
            val session = newSession(FakeSource())
            session.await { it.month != null }

            val tomorrow = today.plusDays(1)
            session.onTime(CalendarTime(now.plus(1, ChronoUnit.DAYS), zone))
            assertEquals(tomorrow, session.selection.selectedDate)
            assertEquals(YearMonth.from(tomorrow), session.selection.visibleMonth)
            session.await { it.today == tomorrow }

            session.selectDate(yesterday)
            session.onTime(CalendarTime(now.plus(2, ChronoUnit.DAYS), zone))
            assertEquals(yesterday, session.selection.selectedDate)
            assertEquals(YearMonth.from(yesterday), session.selection.visibleMonth)
        }

    @Test
    fun `an external generation change reloads the visible month`() =
        runBlocking {
            val source = FakeSource(rangeWith(missedDose()))
            val session = newSession(source)
            session.await { it.month != null }

            session.selectDate(yesterday)
            val selected = session.await { it.selectedDay is SelectedDayState.Loaded }
            assertEquals(1, source.reads)
            val row = (selected.selectedDay as SelectedDayState.Loaded).rows.single()
            assertEquals(DayState.MISSED, row.row.state)

            source.range = rangeWith(missedDose().copy(status = DoseStatus.TAKEN))
            source.generation.value += 1

            val updated =
                session.await {
                    (it.selectedDay as? SelectedDayState.Loaded)
                        ?.rows
                        ?.singleOrNull()
                        ?.row
                        ?.state == DayState.TAKEN
                }
            assertEquals(2, source.reads)
            assertEquals(
                DayState.TAKEN,
                (updated.selectedDay as SelectedDayState.Loaded)
                    .rows
                    .single()
                    .row.state,
            )
        }

    @Test
    fun `confirming a non-today action performs it and reloads the month`() =
        runBlocking {
            val source = FakeSource(rangeWith(missedDose()))
            var calls = 0
            val session =
                newSession(source) { _, target ->
                    calls++
                    val doseId = (target as DoseTarget.Existing).doseId
                    source.range =
                        source.range.copy(
                            doses =
                                source.range.doses.map { dose ->
                                    if (dose.id == doseId) {
                                        dose.copy(status = DoseStatus.TAKEN, actedAt = now)
                                    } else {
                                        dose
                                    }
                                },
                        )
                    source.generation.value += 1
                }
            session.await { it.month != null }
            session.selectDate(yesterday)
            val selected = session.await { it.selectedDay is SelectedDayState.Loaded }
            val row = (selected.selectedDay as SelectedDayState.Loaded).rows.single().row

            session.requestAction(row, DoseAction.TAKE)
            assertEquals(0, calls)
            val pending = session.await { it.pendingAction != null }
            assertEquals(row, pending.pendingAction?.row)

            session.confirmAction()

            val updated =
                session.await {
                    (it.selectedDay as? SelectedDayState.Loaded)
                        ?.rows
                        ?.singleOrNull()
                        ?.row
                        ?.state == DayState.TAKEN
                }
            assertEquals(1, calls)
            assertEquals(2, source.reads)
            assertNull(updated.pendingAction)
        }

    @Test
    fun `showMonth navigates like the arrows and falls back to today in the current month`() =
        runBlocking {
            val session = newSession(FakeSource())
            session.await { it.month != null }

            session.showMonth(YearMonth.of(2027, 2))
            assertEquals(YearMonth.of(2027, 2), session.selection.visibleMonth)
            assertEquals(LocalDate.of(2027, 2, 1), session.selection.selectedDate)
            assertEquals(false, session.selection.followToday)

            session.showMonth(YearMonth.of(2026, 12))
            assertEquals(YearMonth.of(2026, 12), session.selection.visibleMonth)
            assertEquals(today, session.selection.selectedDate)
            assertEquals(true, session.selection.followToday)
        }

    @Test
    fun `showMonth to the visible month keeps the selection and a pending confirmation`() =
        runBlocking {
            val session = newSession(FakeSource(rangeWith(missedDose())))
            session.await { it.month != null }
            session.selectDate(yesterday)
            val selected = session.await { it.selectedDay is SelectedDayState.Loaded }
            val row = (selected.selectedDay as SelectedDayState.Loaded).rows.single().row
            session.requestAction(row, DoseAction.TAKE)
            session.await { it.pendingAction != null }

            session.showMonth(YearMonth.from(yesterday))

            assertEquals(yesterday, session.selection.selectedDate)
            assertEquals(
                row,
                session.state.value.pendingAction
                    ?.row,
            )
        }

    @Test
    fun `showMonth to another month clears a pending confirmation`() =
        runBlocking {
            val session = newSession(FakeSource(rangeWith(missedDose())))
            session.await { it.month != null }
            session.selectDate(yesterday)
            val selected = session.await { it.selectedDay is SelectedDayState.Loaded }
            val row = (selected.selectedDay as SelectedDayState.Loaded).rows.single().row
            session.requestAction(row, DoseAction.TAKE)
            session.await { it.pendingAction != null }

            session.showMonth(YearMonth.from(yesterday).plusMonths(1))

            assertNull(session.await { it.pendingAction == null }.pendingAction)
        }
}
