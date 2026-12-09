package es.ishigooka.iforgor.alarm

import java.time.Instant

/**
 * The single active ring: which doses it covers and when it times out.
 *
 * A second alarm merges into the active ring instead of starting a second
 * sound or resetting the ring deadline (R3, R9, H3). The class is pure Kotlin
 * and synchronized, so the lifecycle is JVM-testable without Android.
 */
class RingSession {
    data class Active(
        val doseIds: Set<Long>,
        val deadline: Instant,
    )

    /**
     * @property active the merged ring.
     * @property deadlineChanged true only when this call established the
     * deadline. A duplicate or merged start must keep the original deadline.
     */
    data class Begin(
        val active: Active,
        val deadlineChanged: Boolean,
    )

    private var current: Active? = null

    /** Establishes the ring on the first start; later starts merge into it. */
    @Synchronized
    fun begin(
        doseIds: Collection<Long>,
        deadline: Instant,
    ): Begin {
        require(doseIds.isNotEmpty()) { "a ring must cover at least one dose" }
        val existing = current
        if (existing == null) {
            val started = Active(doseIds = doseIds.toSet(), deadline = deadline)
            current = started
            return Begin(active = started, deadlineChanged = true)
        }
        val merged = existing.copy(doseIds = existing.doseIds + doseIds)
        current = merged
        return Begin(active = merged, deadlineChanged = false)
    }

    /** Clears the ring; returns the ring that ended, or null if none was active. */
    @Synchronized
    fun end(): Active? {
        val ended = current
        current = null
        return ended
    }

    @Synchronized
    fun active(): Active? = current
}
