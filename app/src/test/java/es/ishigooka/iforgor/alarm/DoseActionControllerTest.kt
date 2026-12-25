package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class DoseActionControllerTest {
    private class FakeRuntime : DoseActionRuntime {
        var applied: Boolean = true
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()

        override suspend fun onAction(
            action: UserAction,
            doseIds: LongArray,
        ): Int {
            gate?.await()
            calls += "$action:${doseIds.single()}"
            failure?.let { throw it }
            return if (applied) doseIds.size else 0
        }

        override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome {
            gate?.await()
            calls += "SNOOZE:${doseIds.single()}"
            failure?.let { throw it }
            return SnoozeOutcome(if (applied) doseIds.toList() else emptyList())
        }

        override suspend fun onSnoozeUntil(
            doseIds: LongArray,
            until: Instant,
        ): SnoozeOutcome {
            gate?.await()
            calls += "SNOOZE_UNTIL:${doseIds.single()}:${until.toEpochMilli()}"
            failure?.let { throw it }
            return SnoozeOutcome(if (applied) doseIds.toList() else emptyList())
        }

        override suspend fun onScheduledAction(
            action: UserAction,
            ruleId: Long,
            scheduledAt: Instant,
        ): Int {
            gate?.await()
            calls += "$action:$ruleId:${scheduledAt.toEpochMilli()}"
            failure?.let { throw it }
            return if (applied) 1 else 0
        }
    }

    private val runtime = FakeRuntime()
    private val controller = DoseActionController(runtime, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun `take applies and returns to idle`() {
        controller.take(7L)

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(listOf("TAKEN:7"), runtime.calls)
    }

    @Test
    fun `skip maps to the skipped action`() {
        controller.skip(7L)

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(listOf("SKIPPED:7"), runtime.calls)
    }

    @Test
    fun `snooze uses the snooze entry`() {
        controller.snooze(7L)

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(listOf("SNOOZE:7"), runtime.calls)
    }

    @Test
    fun `a projected occurrence take uses the scheduled action`() {
        val at = Instant.parse("2026-12-20T08:00:00Z")

        controller.takeScheduled(7L, at)

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(listOf("TAKEN:7:${at.toEpochMilli()}"), runtime.calls)
    }

    @Test
    fun `perform routes an existing target through the dose entry`() {
        controller.perform(DoseAction.TAKE, DoseTarget.Existing(7L))

        assertEquals(listOf("TAKEN:7"), runtime.calls)
    }

    @Test
    fun `perform routes a scheduled target through the scheduled entry`() {
        val at = Instant.parse("2026-12-20T08:00:00Z")

        controller.perform(DoseAction.SKIP, DoseTarget.Scheduled(7L, at))

        assertEquals(listOf("SKIPPED:7:${at.toEpochMilli()}"), runtime.calls)
    }

    @Test
    fun `perform leaves a scheduled snooze as a no-op`() {
        val at = Instant.parse("2026-12-20T08:00:00Z")

        controller.perform(DoseAction.SNOOZE, DoseTarget.Scheduled(7L, at))

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(emptyList<String>(), runtime.calls)
    }

    @Test
    fun `a rejected action publishes Rejected`() {
        runtime.applied = false

        controller.take(7L)

        assertEquals(DoseActionState.Rejected, controller.state.value)
    }

    @Test
    fun `a thrown action publishes Failed`() {
        val cause = IllegalStateException("db")
        runtime.failure = cause

        controller.take(7L)

        assertEquals(DoseActionState.Failed(cause), controller.state.value)
    }

    @Test
    fun `a second action while one is running is ignored`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take(1L)
        assertEquals(DoseActionState.Running, controller.state.value)
        controller.skip(2L)

        gate.complete(Unit)

        assertEquals(DoseActionState.Idle, controller.state.value)
        assertEquals(listOf("TAKEN:1"), runtime.calls)
    }
}
