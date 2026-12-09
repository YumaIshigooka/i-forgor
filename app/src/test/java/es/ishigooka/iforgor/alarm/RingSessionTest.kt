package es.ishigooka.iforgor.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RingSessionTest {
    private val first = Instant.parse("2026-12-07T07:00:00Z")
    private val later = Instant.parse("2026-12-07T07:10:00Z")

    @Test
    fun `R9 a duplicate start keeps the original ring deadline`() {
        val session = RingSession()
        session.begin(listOf(1L), first)

        val duplicate = session.begin(listOf(1L), later)

        assertEquals(setOf(1L), duplicate.active.doseIds)
        assertEquals(first, duplicate.active.deadline)
        assertFalse(duplicate.deadlineChanged)
        assertEquals(first, session.active()?.deadline)
    }

    @Test
    fun `H3 a second alarm merges into the active ring without a new deadline`() {
        val session = RingSession()
        session.begin(listOf(1L), first)

        val merged = session.begin(listOf(2L), later)

        assertEquals(setOf(1L, 2L), merged.active.doseIds)
        assertEquals(first, merged.active.deadline)
        assertFalse(merged.deadlineChanged)
    }

    @Test
    fun `R9 end clears the ring and the next start gets a fresh deadline`() {
        val session = RingSession()
        session.begin(listOf(1L), first)

        assertEquals(setOf(1L), session.end()?.doseIds)
        assertNull(session.active())

        val restarted = session.begin(listOf(2L), later)
        assertTrue(restarted.deadlineChanged)
        assertEquals(later, restarted.active.deadline)
        assertEquals(setOf(2L), restarted.active.doseIds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a ring must cover at least one dose`() {
        RingSession().begin(emptyList(), first)
    }
}
