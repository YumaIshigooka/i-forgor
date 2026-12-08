package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmPolicyTest {

    private val zone: ZoneId = ZoneId.of("Europe/Madrid")
    private val defaults = AlarmSettings()

    private fun at(value: String): Instant = Instant.parse(value)

    private fun rule(
        id: Long = 1L,
        pillId: Long = 10L,
        time: String = "08:00",
        enabled: Boolean = true,
    ): AlarmRule = AlarmRule(
        id = id,
        pillId = pillId,
        defaultTime = LocalTime.parse(time),
        enabled = enabled,
    )

    private fun dose(
        id: Long = 1L,
        rule: AlarmRule = rule(),
        date: LocalDate = LocalDate.of(2026, 12, 7),
        scheduledAt: Instant = at("2026-12-07T07:00:00Z"),
        status: DoseStatus = DoseStatus.PENDING,
        snoozedUntil: Instant? = null,
        autoSnoozeCount: Int = 0,
    ): Dose = Dose(
        id = id,
        ruleId = rule.id,
        pillId = rule.pillId,
        localDate = date,
        scheduledAt = scheduledAt,
        status = status,
        snoozedUntil = snoozedUntil,
        autoSnoozeCount = autoSnoozeCount,
    )

    private fun plan(
        now: Instant,
        doses: List<Dose>,
        rules: List<AlarmRule> = listOf(rule()),
        settings: AlarmSettings = defaults,
    ): AlarmPlan = AlarmPolicy.evaluate(now, zone, settings, rules, doses)

    // ---------------------------------------------------------------- A

    @Test
    fun `A1 a dose due now rings`() {
        val d = dose()
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `A2 a dose seven minutes late rings`() {
        val d = dose()
        val p = plan(at("2026-12-07T07:07:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
    }

    @Test
    fun `A3 late by exactly grace still rings`() {
        val d = dose()
        val p = plan(at("2026-12-07T08:00:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `A4 one minute past grace is missed`() {
        val d = dose()
        val p = plan(at("2026-12-07T08:01:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.missed)
    }

    @Test
    fun `A5 four hours late is missed`() {
        val d = dose()
        val p = plan(at("2026-12-07T11:00:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.missed)
    }

    @Test
    fun `A6 a newer due dose supersedes an older one`() {
        val olderRule = rule(id = 1, pillId = 10, time = "08:00")
        val newerRule = rule(id = 2, pillId = 20, time = "12:00")
        val older = dose(id = 1, rule = olderRule, scheduledAt = at("2026-12-07T07:00:00Z"))
        val newer = dose(id = 2, rule = newerRule, scheduledAt = at("2026-12-07T11:00:00Z"))

        val p = plan(
            at("2026-12-07T11:05:00Z"),
            listOf(older, newer),
            listOf(olderRule, newerRule),
        )

        assertEquals(listOf(newer), p.ring?.doses)
        assertEquals(listOf(older), p.missed)
    }

    @Test
    fun `A7 doses with the same instant form one ring group`() {
        val r1 = rule(id = 1, pillId = 10, time = "08:00")
        val r2 = rule(id = 2, pillId = 20, time = "08:00")
        val d1 = dose(id = 1, rule = r1)
        val d2 = dose(id = 2, rule = r2)

        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d1, d2), listOf(r1, r2))

        assertEquals(2, p.ring?.doses?.size)
        assertEquals(at("2026-12-07T07:00:00Z"), p.ring?.scheduledAt)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `A8 a newer dose cancels an older snooze`() {
        val olderRule = rule(id = 1, pillId = 10, time = "08:00")
        val newerRule = rule(id = 2, pillId = 20, time = "12:00")
        val older = dose(
            id = 1,
            rule = olderRule,
            scheduledAt = at("2026-12-07T07:00:00Z"),
            snoozedUntil = at("2026-12-07T14:00:00Z"),
        )
        val newer = dose(id = 2, rule = newerRule, scheduledAt = at("2026-12-07T11:00:00Z"))

        val p = plan(
            at("2026-12-07T11:00:00Z"),
            listOf(older, newer),
            listOf(olderRule, newerRule),
        )

        assertEquals(listOf(newer), p.ring?.doses)
        assertEquals(listOf(older), p.missed)
        assertTrue(p.rearm.snoozes.isEmpty())
    }

    // ---------------------------------------------------------------- B

    @Test
    fun `B1 manual snooze for ten minutes is accepted`() {
        val d = dose()
        val decision = AlarmPolicy.onManualSnooze(
            d,
            at("2026-12-07T07:10:00Z"),
            at("2026-12-07T07:00:00Z"),
        )

        assertEquals(SnoozeDecision.Accepted(at("2026-12-07T07:10:00Z")), decision)
    }

    @Test
    fun `B2 manual snooze until a chosen time is accepted`() {
        val d = dose()
        val decision = AlarmPolicy.onManualSnooze(
            d,
            at("2026-12-07T13:00:00Z"),
            at("2026-12-07T07:00:00Z"),
        )

        assertTrue(decision is SnoozeDecision.Accepted)
        assertEquals(at("2026-12-07T13:00:00Z"), (decision as SnoozeDecision.Accepted).until)
    }

    @Test
    fun `B3 a past snooze target is rejected`() {
        val decision = AlarmPolicy.onManualSnooze(
            dose(),
            at("2026-12-07T06:59:00Z"),
            at("2026-12-07T07:00:00Z"),
        )

        assertEquals(SnoozeDecision.Rejected, decision)
    }

    @Test
    fun `B4 ten manual snoozes in a row are never capped`() {
        val now = at("2026-12-07T07:00:00Z")
        val decisions = (1..10).map { index ->
            AlarmPolicy.onManualSnooze(dose(), now.plusSeconds(60L * index), now)
        }

        assertTrue(decisions.all { it is SnoozeDecision.Accepted })
    }

    @Test
    fun `B5 manual snooze resets the automatic count`() {
        val d = dose(autoSnoozeCount = 3)
        val decision = AlarmPolicy.onManualSnooze(
            d,
            at("2026-12-07T07:10:00Z"),
            at("2026-12-07T07:00:00Z"),
        )

        assertTrue(decision is SnoozeDecision.Accepted && decision.resetAutoSnooze)
    }

    @Test
    fun `B6 a timeout after a manual snooze starts at ten minutes`() {
        val decision = AlarmPolicy.onTimeout(
            dose(autoSnoozeCount = 0),
            at("2026-12-07T07:10:00Z"),
            defaults,
        )

        assertEquals(
            TimeoutDecision.AutoSnooze(at("2026-12-07T07:20:00Z"), 1),
            decision,
        )
    }

    @Test
    fun `B7 manual snooze while ringing is accepted`() {
        // RINGING is transient and never persisted, so the row is PENDING.
        val decision = AlarmPolicy.onManualSnooze(
            dose(),
            at("2026-12-07T07:10:00Z"),
            at("2026-12-07T07:00:00Z"),
        )

        assertTrue(decision is SnoozeDecision.Accepted)
    }

    // ---------------------------------------------------------------- C

    @Test
    fun `C1 the first timeout snoozes for ten minutes`() {
        val now = at("2026-12-07T07:10:00Z")
        val decision = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 0), now, defaults)

        assertEquals(TimeoutDecision.AutoSnooze(now.plusSeconds(600), 1), decision)
    }

    @Test
    fun `C2 timeouts two to four use the geometric ladder`() {
        val now = at("2026-12-07T07:10:00Z")

        val second = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 1), now, defaults)
        val third = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 2), now, defaults)
        val fourth = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 3), now, defaults)

        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(20 * 60), 2),
            second,
        )
        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(40 * 60), 3),
            third,
        )
        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(80 * 60), 4),
            fourth,
        )
    }

    @Test
    fun `C3 the fifth timeout is missed`() {
        val d = dose(autoSnoozeCount = 4)
        val decision = AlarmPolicy.onTimeout(d, at("2026-12-07T07:10:00Z"), defaults)

        assertEquals(TimeoutDecision.Miss(d), decision)
    }

    @Test
    fun `C4 after the cap the dose never rings again`() {
        val d = dose(status = DoseStatus.MISSED, autoSnoozeCount = 4)
        val p = plan(at("2026-12-07T08:00:00Z"), listOf(d))

        assertEquals(TimeoutDecision.Ignored, AlarmPolicy.onTimeout(d, at("2026-12-07T08:00:00Z"), defaults))
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `C5 the delay is measured from the timeout not the schedule`() {
        val now = at("2026-12-07T10:00:00Z")
        val decision = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 0), now, defaults)

        assertEquals(now.plusSeconds(600), (decision as TimeoutDecision.AutoSnooze).until)
    }

    @Test
    fun `C6 manual snoozes do not consume automatic attempts`() {
        val now = at("2026-12-07T07:10:00Z")
        val manual = AlarmPolicy.onManualSnooze(
            dose(autoSnoozeCount = 3),
            now.plusSeconds(600),
            now,
        )
        assertTrue(manual is SnoozeDecision.Accepted)

        // The repository resets the count to 0 when applying the manual snooze.
        val first = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 0), now, defaults)
        val second = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 1), now, defaults)

        assertEquals(now.plusSeconds(600), (first as TimeoutDecision.AutoSnooze).until)
        assertEquals(now.plusSeconds(1200), (second as TimeoutDecision.AutoSnooze).until)
    }

    // ---------------------------------------------------------------- D

    @Test
    fun `D1 a missed dose on boot does not ring`() {
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(dose(status = DoseStatus.MISSED)))

        assertNull(p.ring)
    }

    @Test
    fun `D2 a missed dose on boot is not re-notified`() {
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(dose(status = DoseStatus.MISSED)))

        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `D3 a missed dose can be taken late`() {
        assertEquals(
            UserActionDecision.Apply,
            AlarmPolicy.onUserAction(dose(status = DoseStatus.MISSED), UserAction.TAKEN),
        )
    }

    @Test
    fun `D4 a missed dose can be skipped late`() {
        assertEquals(
            UserActionDecision.Apply,
            AlarmPolicy.onUserAction(dose(status = DoseStatus.MISSED), UserAction.SKIPPED),
        )
    }

    @Test
    fun `D5 dismissing the notification leaves it missed`() {
        assertEquals(
            UserActionDecision.Ignore,
            AlarmPolicy.onUserAction(dose(status = DoseStatus.MISSED), UserAction.DISMISS),
        )
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(dose(status = DoseStatus.MISSED)))
        assertTrue(p.missed.isEmpty())
    }

    // ---------------------------------------------------------------- E

    @Test
    fun `E1 boot with a dose within grace rings`() {
        val d = dose()
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
    }

    @Test
    fun `E2 boot with a dose beyond grace misses`() {
        val d = dose()
        val p = plan(at("2026-12-07T08:30:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.missed)
    }

    @Test
    fun `E3 boot with an existing dose is a no-op`() {
        val d = dose()
        val now = at("2026-12-07T07:30:00Z")

        assertEquals(plan(now, listOf(d)), plan(now, listOf(d)))
    }

    @Test
    fun `E4 a future snooze is re-armed, not rung`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.rearm.snoozes)
        assertEquals(at("2026-12-08T07:00:00Z"), p.rearm.next.single().scheduledAt)
    }

    @Test
    fun `E5 a past snooze rings even beyond grace`() {
        val r = rule(time = "06:00")
        val d = dose(
            rule = r,
            scheduledAt = at("2026-12-07T05:00:00Z"),
            snoozedUntil = at("2026-12-07T06:00:00Z"),
        )
        val p = plan(at("2026-12-07T09:00:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `E6 two boots in a row are identical`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))
        val now = at("2026-12-07T07:00:00Z")

        assertEquals(plan(now, listOf(d)), plan(now, listOf(d)))
    }

    // ---------------------------------------------------------------- F

    @Test
    fun `F1 a disabled rule is stale and never rings`() {
        val disabled = rule(enabled = false)
        val d = dose(rule = disabled)
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d), listOf(disabled))

        assertEquals(listOf(d), p.stale)
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
        assertTrue(p.rearm.next.isEmpty())
    }

    @Test
    fun `F2 a deleted rule leaves a stale dose`() {
        val d = dose(rule = rule(id = 99))
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d), emptyList())

        assertEquals(listOf(d), p.stale)
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `F3 a pending dose after a rule time edit is stale`() {
        val edited = rule(time = "09:00")
        // The old 08:00 dose was not cleaned up.
        val d = dose(rule = edited, scheduledAt = at("2026-12-07T07:00:00Z"))
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d), listOf(edited))

        assertEquals(listOf(d), p.stale)
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
        assertEquals(at("2026-12-07T08:00:00Z"), p.rearm.next.single().scheduledAt)
    }

    // ---------------------------------------------------------------- G

    @Test
    fun `G1 a duplicate broadcast does not duplicate the ring`() {
        val d = dose()
        val now = at("2026-12-07T07:00:00Z")

        val first = plan(now, listOf(d))
        val second = plan(now, listOf(d))

        assertEquals(first, second)
        assertEquals(1, first.ring?.doses?.size)
    }

    @Test
    fun `G2 a snooze alarm racing boot is idempotent`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))

        val before = plan(at("2026-12-07T07:00:00Z"), listOf(d))
        assertNull(before.ring)

        val atTarget = plan(at("2026-12-07T07:30:00Z"), listOf(d))
        val again = plan(at("2026-12-07T07:30:00Z"), listOf(d))

        assertEquals(listOf(d), atTarget.ring?.doses)
        assertEquals(atTarget, again)

        // A duplicate timeout while the dose is snoozed must not snooze it twice.
        assertEquals(
            TimeoutDecision.Ignored,
            AlarmPolicy.onTimeout(d, at("2026-12-07T07:00:00Z"), defaults),
        )
    }

    @Test
    fun `G3 a timezone change reschedules without a double fire`() {
        val now = at("2026-12-07T06:00:00Z")
        val madrid = AlarmPolicy.evaluate(now, zone, defaults, listOf(rule()), emptyList())
        val utc = AlarmPolicy.evaluate(now, ZoneId.of("UTC"), defaults, listOf(rule()), emptyList())

        assertEquals(at("2026-12-07T07:00:00Z"), madrid.rearm.next.single().scheduledAt)
        assertEquals(at("2026-12-07T08:00:00Z"), utc.rearm.next.single().scheduledAt)

        // The old-zone dose is stale, so it cannot fire twice.
        val stale = AlarmPolicy.evaluate(now, ZoneId.of("UTC"), defaults, listOf(rule()), listOf(dose()))
        assertEquals(listOf(dose()), stale.stale)
        assertNull(stale.ring)
    }
}
