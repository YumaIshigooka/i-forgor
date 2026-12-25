package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class RingActionControllerTest {
    private class FakeRingRuntime : RingActions {
        var applied: Boolean = true
        var failure: Throwable? = null
        var gate: CompletableDeferred<Unit>? = null
        val calls = mutableListOf<String>()

        override suspend fun onAction(
            action: UserAction,
            doseIds: LongArray,
        ): Int {
            gate?.await()
            calls += "$action:${doseIds.joinToString(",")}"
            failure?.let { throw it }
            return if (applied) doseIds.size else 0
        }

        override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome {
            gate?.await()
            calls += "SNOOZE:${doseIds.joinToString(",")}"
            failure?.let { throw it }
            return SnoozeOutcome(if (applied) doseIds.toList() else emptyList())
        }

        override suspend fun onSnoozeUntil(
            doseIds: LongArray,
            until: Instant,
        ): SnoozeOutcome {
            gate?.await()
            calls += "SNOOZE_UNTIL:${doseIds.joinToString(",")}:${until.toEpochMilli()}"
            failure?.let { throw it }
            return SnoozeOutcome(if (applied) doseIds.toList() else emptyList())
        }
    }

    private class FakeListRuntime : DoseActionRuntime {
        val calls = mutableListOf<String>()

        override suspend fun onAction(
            action: UserAction,
            doseIds: LongArray,
        ): Int {
            calls += "$action:${doseIds.joinToString(",")}"
            return doseIds.size
        }

        override suspend fun onSnooze(doseIds: LongArray): SnoozeOutcome = SnoozeOutcome(doseIds.toList())

        override suspend fun onScheduledAction(
            action: UserAction,
            ruleId: Long,
            scheduledAt: Instant,
        ): Int = 1
    }

    private val runtime = FakeRingRuntime()
    private val runner = DoseActionRunner(CoroutineScope(Dispatchers.Unconfined))
    private val controller = RingActionController(runtime, runner)
    private val ids = longArrayOf(7L)

    @Test
    fun `take applies and records the ring action kind`() {
        controller.take(ids)

        assertEquals(
            RingActionState.Finished(RingActionKind.TAKE, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("TAKEN:7"), runtime.calls)
    }

    @Test
    fun `skip maps to the skipped action`() {
        controller.skip(ids)

        assertEquals(
            RingActionState.Finished(RingActionKind.SKIP, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("SKIPPED:7"), runtime.calls)
    }

    @Test
    fun `snooze uses the snooze entry`() {
        controller.snooze(ids)

        assertEquals(
            RingActionState.Finished(RingActionKind.SNOOZE, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("SNOOZE:7"), runtime.calls)
    }

    @Test
    fun `snooze until passes the chosen target`() {
        val until = Instant.parse("2026-12-20T09:30:00Z")

        controller.snoozeUntil(ids, until)

        assertEquals(
            RingActionState.Finished(RingActionKind.SNOOZE_UNTIL, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("SNOOZE_UNTIL:7:${until.toEpochMilli()}"), runtime.calls)
    }

    @Test
    fun `a rejected action finishes as rejected for its action kind`() {
        runtime.applied = false

        controller.take(ids)

        assertEquals(
            RingActionState.Finished(RingActionKind.TAKE, DoseActionOutcome.Rejected),
            controller.state.value,
        )
    }

    @Test
    fun `a thrown action finishes as failed for its action kind`() {
        val cause = IllegalStateException("db")
        runtime.failure = cause

        controller.skip(ids)

        assertEquals(
            RingActionState.Finished(RingActionKind.SKIP, DoseActionOutcome.Failed(cause)),
            controller.state.value,
        )
    }

    @Test
    fun `a second ring action while one is running is ignored`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take(longArrayOf(1L))
        assertEquals(RingActionState.Running, controller.state.value)
        controller.skip(longArrayOf(2L))

        gate.complete(Unit)

        assertEquals(
            RingActionState.Finished(RingActionKind.TAKE, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("TAKEN:1"), runtime.calls)
    }

    @Test
    fun `the list and ring share one single flight`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate
        val listRuntime = FakeListRuntime()
        val list = DoseActionController(listRuntime, runner)

        controller.take(longArrayOf(1L))
        list.take(2L)

        gate.complete(Unit)

        assertEquals(
            RingActionState.Finished(RingActionKind.TAKE, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(emptyList<String>(), listRuntime.calls)
    }

    @Test
    fun `consumeError clears a rejection but keeps an applied close`() {
        runtime.applied = false
        controller.take(ids)

        controller.consumeError()
        assertEquals(RingActionState.Idle, controller.state.value)

        runtime.applied = true
        controller.take(ids)
        controller.consumeError()
        assertEquals(
            RingActionState.Finished(RingActionKind.TAKE, DoseActionOutcome.Applied),
            controller.state.value,
        )
    }
}
