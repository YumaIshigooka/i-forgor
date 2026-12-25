package es.ishigooka.iforgor.alarm

import es.ishigooka.iforgor.domain.UserAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val session = "ring-a"

    private fun finished(
        kind: RingActionKind,
        outcome: DoseActionOutcome,
        sessionId: String = session,
    ) = RingActionState.Finished(sessionId, kind, outcome)

    @Test
    fun `take applies and records the ring action kind`() {
        controller.take(session, ids)

        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)
        assertEquals(listOf("TAKEN:7"), runtime.calls)
    }

    @Test
    fun `skip maps to the skipped action`() {
        controller.skip(session, ids)

        assertEquals(finished(RingActionKind.SKIP, DoseActionOutcome.Applied), controller.state.value)
        assertEquals(listOf("SKIPPED:7"), runtime.calls)
    }

    @Test
    fun `snooze uses the snooze entry`() {
        controller.snooze(session, ids)

        assertEquals(finished(RingActionKind.SNOOZE, DoseActionOutcome.Applied), controller.state.value)
        assertEquals(listOf("SNOOZE:7"), runtime.calls)
    }

    @Test
    fun `snooze until passes the chosen target`() {
        val until = Instant.parse("2026-12-20T09:30:00Z")

        controller.snoozeUntil(session, ids, until)

        assertEquals(
            finished(RingActionKind.SNOOZE_UNTIL, DoseActionOutcome.Applied),
            controller.state.value,
        )
        assertEquals(listOf("SNOOZE_UNTIL:7:${until.toEpochMilli()}"), runtime.calls)
    }

    @Test
    fun `a rejected action finishes as rejected for its action kind`() {
        runtime.applied = false

        controller.take(session, ids)

        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Rejected), controller.state.value)
    }

    @Test
    fun `a thrown action finishes as failed for its action kind`() {
        val cause = IllegalStateException("db")
        runtime.failure = cause

        controller.skip(session, ids)

        assertEquals(
            finished(RingActionKind.SKIP, DoseActionOutcome.Failed(cause)),
            controller.state.value,
        )
    }

    @Test
    fun `a running action is busy to its own surface`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take(session, ids)

        assertTrue(controller.busy.value)
        assertEquals(RingActionState.Idle, controller.state.value)

        gate.complete(Unit)

        assertFalse(controller.busy.value)
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)
    }

    @Test
    fun `a second ring action while one is running is ignored`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take(session, ids)
        controller.skip("ring-b", longArrayOf(2L))

        gate.complete(Unit)

        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)
        assertEquals(listOf("TAKEN:7"), runtime.calls)
    }

    @Test
    fun `the list and ring share one observable single flight`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate
        val listRuntime = FakeListRuntime()
        val list = DoseActionController(listRuntime, runner)

        controller.take(session, ids)
        list.take(2L)

        assertTrue(controller.busy.value)
        assertTrue(list.busy.value)
        assertEquals(emptyList<String>(), listRuntime.calls)

        gate.complete(Unit)

        assertFalse(controller.busy.value)
        assertFalse(list.busy.value)
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)
    }

    @Test
    fun `a stale finished ring result does not belong to the next ring`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take("ring-a", ids)
        controller.startRing()
        assertEquals(RingActionState.Idle, controller.state.value)

        gate.complete(Unit)

        val stale = controller.state.value
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied, "ring-a"), stale)
        assertNull(stale.finishedFor("ring-b"))
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied, "ring-a"), stale.finishedFor("ring-a"))
    }

    @Test
    fun `a rotation keeps the in-flight result for the same ring session`() {
        val gate = CompletableDeferred<Unit>()
        runtime.gate = gate

        controller.take(session, ids)
        gate.complete(Unit)

        assertEquals(
            finished(RingActionKind.TAKE, DoseActionOutcome.Applied),
            controller.state.value.finishedFor(session),
        )
    }

    @Test
    fun `starting a ring clears a finished result`() {
        controller.take(session, ids)
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)

        controller.startRing()

        assertEquals(RingActionState.Idle, controller.state.value)
    }

    @Test
    fun `consumeError is scoped to the session and keeps an applied close`() {
        runtime.applied = false
        controller.take(session, ids)

        controller.consumeError("ring-b")
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Rejected), controller.state.value)

        controller.consumeError(session)
        assertEquals(RingActionState.Idle, controller.state.value)

        runtime.applied = true
        controller.take(session, ids)
        controller.consumeError(session)
        assertEquals(finished(RingActionKind.TAKE, DoseActionOutcome.Applied), controller.state.value)
    }

    @Test
    fun `cancelling the application scope clears the busy gate`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val gatedRuntime = FakeRingRuntime()
        gatedRuntime.gate = CompletableDeferred()
        val gatedController =
            RingActionController(
                gatedRuntime,
                DoseActionRunner(scope),
            )

        gatedController.take(session, ids)
        assertTrue(gatedController.busy.value)

        scope.cancel()

        assertFalse(gatedController.busy.value)
        assertEquals(RingActionState.Idle, gatedController.state.value)
    }
}
