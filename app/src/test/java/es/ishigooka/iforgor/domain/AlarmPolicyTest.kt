package es.ishigooka.iforgor.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
        start: LocalDate? = null,
        end: LocalDate? = null,
    ): AlarmRule =
        AlarmRule(
            id = id,
            pillId = pillId,
            defaultTime = LocalTime.parse(time),
            enabled = enabled,
            startDate = start,
            endDate = end,
        )

    private fun dose(
        id: Long = 1L,
        rule: AlarmRule = rule(),
        date: LocalDate = LocalDate.of(2026, 12, 7),
        scheduledAt: Instant = at("2026-12-07T07:00:00Z"),
        status: DoseStatus = DoseStatus.PENDING,
        snoozedUntil: Instant? = null,
        autoSnoozeCount: Int = 0,
    ): Dose =
        Dose(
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

        val p =
            plan(
                at("2026-12-07T11:05:00Z"),
                listOf(older, newer),
                listOf(olderRule, newerRule),
            )

        assertEquals(listOf(newer), p.ring?.doses)
        assertEquals(listOf(older), p.missed)
    }

    @Test
    fun `A6b a newer beyond-grace dose misses the whole group`() {
        val olderRule = rule(id = 1, pillId = 10, time = "08:00")
        val newerRule = rule(id = 2, pillId = 20, time = "12:00")
        val older = dose(id = 1, rule = olderRule, scheduledAt = at("2026-12-07T07:00:00Z"))
        val newer = dose(id = 2, rule = newerRule, scheduledAt = at("2026-12-07T11:00:00Z"))

        val p =
            plan(
                at("2026-12-07T13:00:00Z"),
                listOf(older, newer),
                listOf(olderRule, newerRule),
            )

        assertNull(p.ring)
        assertEquals(listOf(older, newer), p.missed)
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
        val older =
            dose(
                id = 1,
                rule = olderRule,
                scheduledAt = at("2026-12-07T07:00:00Z"),
                snoozedUntil = at("2026-12-07T14:00:00Z"),
            )
        val newer = dose(id = 2, rule = newerRule, scheduledAt = at("2026-12-07T11:00:00Z"))

        val p =
            plan(
                at("2026-12-07T11:00:00Z"),
                listOf(older, newer),
                listOf(olderRule, newerRule),
            )

        assertEquals(listOf(newer), p.ring?.doses)
        assertEquals(listOf(older), p.missed)
        assertTrue(p.rearm.snoozes.isEmpty())
    }

    @Test
    fun `R2 the superseding dose uses its snooze target and includes the target instant`() {
        val snoozed =
            dose(
                id = 2,
                scheduledAt = at("2026-12-07T07:00:00Z"),
                snoozedUntil = at("2026-12-07T09:00:00Z"),
            )
        val boundary = dose(id = 3, scheduledAt = at("2026-12-07T10:00:00Z"))
        val now = at("2026-12-07T08:00:00Z")

        assertEquals(
            snoozed,
            AlarmPolicy.supersedingDose(listOf(snoozed, boundary), now, at("2026-12-07T09:00:00Z")),
        )
        assertEquals(
            boundary,
            AlarmPolicy.supersedingDose(listOf(boundary), now, at("2026-12-07T10:00:00Z")),
        )
        assertNull(AlarmPolicy.supersedingDose(listOf(boundary), now, at("2026-12-07T09:59:00Z")))
    }

    @Test
    fun `R2 a superseding dose is global and must still be pending`() {
        val now = at("2026-12-07T08:00:00Z")
        val otherPill =
            dose(
                id = 4,
                rule = rule(id = 4, pillId = 99, time = "09:30"),
                scheduledAt = at("2026-12-07T09:00:00Z"),
            )
        val terminal = dose(id = 5, status = DoseStatus.TAKEN)

        assertEquals(
            otherPill,
            AlarmPolicy.supersedingDose(listOf(otherPill, terminal), now, at("2026-12-07T12:00:00Z")),
        )
        assertNull(AlarmPolicy.supersedingDose(listOf(terminal), now, at("2026-12-07T12:00:00Z")))
    }

    // ---------------------------------------------------------------- B

    @Test
    fun `B1 manual snooze for ten minutes is accepted`() {
        val d = dose()
        val decision =
            AlarmPolicy.onManualSnooze(
                d,
                at("2026-12-07T07:10:00Z"),
                at("2026-12-07T07:00:00Z"),
            )

        assertEquals(SnoozeDecision.Accepted(at("2026-12-07T07:10:00Z")), decision)
    }

    @Test
    fun `B2 manual snooze until a chosen time is accepted`() {
        val decision =
            AlarmPolicy.onManualSnooze(
                dose(),
                at("2026-12-07T13:00:00Z"),
                at("2026-12-07T07:00:00Z"),
            )

        assertTrue(decision is SnoozeDecision.Accepted)
    }

    @Test
    fun `B3 a past or equal snooze target is rejected`() {
        val now = at("2026-12-07T07:00:00Z")

        assertEquals(
            SnoozeDecision.Rejected,
            AlarmPolicy.onManualSnooze(dose(), at("2026-12-07T06:59:00Z"), now),
        )
        assertEquals(
            SnoozeDecision.Rejected,
            AlarmPolicy.onManualSnooze(dose(), now, now),
        )
    }

    @Test
    fun `B4 ten manual snoozes in a row are never capped`() {
        val now = at("2026-12-07T07:00:00Z")
        var current = dose()
        val decisions =
            (1..10).map { index ->
                val decision =
                    AlarmPolicy.onManualSnooze(
                        current,
                        now.plusSeconds(60L * index),
                        now,
                    )
                if (decision is SnoozeDecision.Accepted) {
                    current =
                        current.copy(
                            snoozeCount = current.snoozeCount + 1,
                            autoSnoozeCount = 0,
                        )
                }
                decision
            }

        assertTrue(decisions.all { it is SnoozeDecision.Accepted })
        assertEquals(10, current.snoozeCount)
    }

    @Test
    fun `manual snooze before the first ring is rejected`() {
        val decision =
            AlarmPolicy.onManualSnooze(
                dose(),
                at("2026-12-07T08:00:00Z"),
                at("2026-12-07T06:00:00Z"),
            )

        assertEquals(SnoozeDecision.Rejected, decision)
    }

    @Test
    fun `manual snooze on a terminal dose is rejected`() {
        val now = at("2026-12-07T07:00:00Z")
        for (status in listOf(DoseStatus.MISSED, DoseStatus.TAKEN, DoseStatus.SKIPPED)) {
            assertEquals(
                SnoozeDecision.Rejected,
                AlarmPolicy.onManualSnooze(
                    dose(status = status),
                    now.plusSeconds(600),
                    now,
                ),
            )
        }
    }

    // ---------------------------------------------------------------- C

    @Test
    fun `C1 the first timeout snoozes for ten minutes`() {
        val now = at("2026-12-07T07:10:00Z")
        val decision = AlarmPolicy.onTimeout(dose(autoSnoozeCount = 0), now, defaults)

        assertEquals(TimeoutDecision.AutoSnooze(now.plusSeconds(600), 0, 1), decision)
    }

    @Test
    fun `C2 timeouts two to four use the geometric ladder`() {
        val now = at("2026-12-07T07:10:00Z")

        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(20 * 60), 1, 2),
            AlarmPolicy.onTimeout(dose(autoSnoozeCount = 1), now, defaults),
        )
        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(40 * 60), 2, 3),
            AlarmPolicy.onTimeout(dose(autoSnoozeCount = 2), now, defaults),
        )
        assertEquals(
            TimeoutDecision.AutoSnooze(now.plusSeconds(80 * 60), 3, 4),
            AlarmPolicy.onTimeout(dose(autoSnoozeCount = 3), now, defaults),
        )
    }

    @Test
    fun `C3 the fifth timeout is missed`() {
        val d = dose(autoSnoozeCount = 4)
        assertEquals(
            TimeoutDecision.Miss(d),
            AlarmPolicy.onTimeout(d, at("2026-12-07T07:10:00Z"), defaults),
        )
    }

    @Test
    fun `C4 after the cap the dose never rings again`() {
        val d = dose(status = DoseStatus.MISSED, autoSnoozeCount = 4)
        val p = plan(at("2026-12-07T08:00:00Z"), listOf(d))

        assertEquals(
            TimeoutDecision.Ignored,
            AlarmPolicy.onTimeout(d, at("2026-12-07T08:00:00Z"), defaults),
        )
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
        var current = dose(autoSnoozeCount = 3)

        val manual = AlarmPolicy.onManualSnooze(current, now.plusSeconds(600), now)
        assertTrue(manual is SnoozeDecision.Accepted)

        // The repository resets the count to 0 when applying the manual snooze.
        current = current.copy(autoSnoozeCount = 0, snoozeCount = 1)
        val first = AlarmPolicy.onTimeout(current, now, defaults) as TimeoutDecision.AutoSnooze
        assertEquals(now.plusSeconds(600), first.until)
        assertEquals(0, first.observedAutoSnoozeCount)
        assertEquals(1, first.newAutoSnoozeCount)

        current = current.copy(autoSnoozeCount = 1, snoozeCount = 2)
        val second =
            AlarmPolicy.onTimeout(current, now.plusSeconds(600), defaults)
                as TimeoutDecision.AutoSnooze
        assertEquals(now.plusSeconds(1800), second.until)
        assertEquals(1, second.observedAutoSnoozeCount)
        assertEquals(2, second.newAutoSnoozeCount)
    }

    @Test
    fun `C7 a timeout while the dose is still snoozed is ignored`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))
        assertEquals(
            TimeoutDecision.Ignored,
            AlarmPolicy.onTimeout(d, at("2026-12-07T07:10:00Z"), defaults),
        )
    }

    @Test
    fun `C8 a count above the cap is missed`() {
        val d = dose(autoSnoozeCount = 5)
        val p = plan(at("2026-12-07T08:00:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.missed)
        assertEquals(
            TimeoutDecision.Miss(d),
            AlarmPolicy.onTimeout(d, at("2026-12-07T08:00:00Z"), defaults),
        )
    }

    @Test
    fun `C9 terminal doses ignore timeouts`() {
        val now = at("2026-12-07T08:00:00Z")
        for (status in listOf(DoseStatus.TAKEN, DoseStatus.SKIPPED)) {
            assertEquals(
                TimeoutDecision.Ignored,
                AlarmPolicy.onTimeout(dose(status = status), now, defaults),
            )
        }
    }

    // ---------------------------------------------------------------- D

    @Test
    fun `C10 a timeout before the first due time is ignored`() {
        assertEquals(
            TimeoutDecision.Ignored,
            AlarmPolicy.onTimeout(dose(), at("2026-12-07T06:00:00Z"), defaults),
        )
    }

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

    @Test
    fun `pending actions apply and terminal actions are ignored`() {
        assertEquals(
            UserActionDecision.Apply,
            AlarmPolicy.onUserAction(dose(status = DoseStatus.PENDING), UserAction.TAKEN),
        )
        for (status in listOf(DoseStatus.TAKEN, DoseStatus.SKIPPED)) {
            assertEquals(
                UserActionDecision.Ignore,
                AlarmPolicy.onUserAction(dose(status = status), UserAction.SKIPPED),
            )
        }
    }

    // ---------------------------------------------------------------- E

    @Test
    fun `E1 an ensured due row within grace rings`() {
        val d = dose()
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
    }

    @Test
    fun `E2 an ensured due row beyond grace misses`() {
        val d = dose()
        val p = plan(at("2026-12-07T08:30:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.missed)
    }

    @Test
    fun `E3 an existing dose is not duplicated`() {
        val d = dose()
        val p = plan(at("2026-12-07T07:30:00Z"), listOf(d))

        assertEquals(1, p.ring?.doses?.size)
        assertTrue(p.missed.isEmpty())
        assertTrue(p.stale.isEmpty())
        assertTrue(p.rescheduled.isEmpty())
    }

    @Test
    fun `E4 a future snooze is re-armed, not rung`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d))

        assertNull(p.ring)
        assertEquals(listOf(d), p.rearm.snoozes)
        assertEquals(
            at("2026-12-08T07:00:00Z"),
            p.rearm.next
                .single()
                .scheduledAt,
        )
    }

    @Test
    fun `E5 a past snooze rings even beyond grace`() {
        val r = rule(time = "06:00")
        val d =
            dose(
                rule = r,
                scheduledAt = at("2026-12-07T05:00:00Z"),
                snoozedUntil = at("2026-12-07T06:00:00Z"),
            )
        val p = plan(at("2026-12-07T09:00:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `E6 two boots in a row do not duplicate the ring`() {
        val d = dose()
        val now = at("2026-12-07T07:30:00Z")

        val first = plan(now, listOf(d))
        val second = plan(now, listOf(d))

        assertEquals(1, first.ring?.doses?.size)
        assertEquals(first.ring, second.ring)
        assertTrue(second.missed.isEmpty())
        assertTrue(second.stale.isEmpty())
        assertTrue(second.rescheduled.isEmpty())
    }

    @Test
    fun `E7 a DST gap occurrence rings at its shifted instant`() {
        val r = rule(time = "02:30")
        val d =
            dose(
                rule = r,
                date = LocalDate.of(2026, 3, 29),
                scheduledAt = at("2026-03-29T01:30:00Z"), // 03:30 CEST
            )
        val p = plan(at("2026-03-29T01:35:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.stale.isEmpty())
    }

    @Test
    fun `E8 a DST overlap occurrence rings once at the earlier offset`() {
        val r = rule(time = "02:30")
        val d =
            dose(
                rule = r,
                date = LocalDate.of(2026, 10, 25),
                scheduledAt = at("2026-10-25T00:30:00Z"), // first 02:30 CEST
            )
        val p = plan(at("2026-10-25T00:31:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
        assertTrue(p.stale.isEmpty())
    }

    @Test
    fun `E9 a midnight occurrence rings at the start of the day`() {
        val r = rule(time = "00:00")
        val d =
            dose(
                rule = r,
                date = LocalDate.of(2026, 12, 7),
                scheduledAt = at("2026-12-06T23:00:00Z"),
            )
        val p = plan(at("2026-12-06T23:05:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
    }

    @Test
    fun `E10 a leap-day occurrence rings`() {
        val d =
            dose(
                date = LocalDate.of(2028, 2, 29),
                scheduledAt = at("2028-02-29T07:00:00Z"),
            )
        val p = plan(at("2028-02-29T07:05:00Z"), listOf(d))

        assertEquals(listOf(d), p.ring?.doses)
    }

    @Test
    fun `E11 a year-boundary occurrence rings`() {
        val r = rule(time = "23:59")
        val d =
            dose(
                rule = r,
                date = LocalDate.of(2026, 12, 31),
                scheduledAt = at("2026-12-31T22:59:00Z"),
            )
        val p = plan(at("2026-12-31T23:00:00Z"), listOf(d), listOf(r))

        assertEquals(listOf(d), p.ring?.doses)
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
    fun `F3 a pending row after a rule time edit is a zone move for the policy`() {
        val edited = rule(time = "09:00")
        // The repository deletes the old 08:00 row on the edit (P7). If a
        // mismatch still reaches the policy, it is a zone move, not an edit.
        val d = dose(rule = edited, scheduledAt = at("2026-12-07T07:00:00Z"))
        // Evaluate before the old instant so this is still a future occurrence
        // moving; an already-due unsnoozed row keeps its due instant (G3).
        val p =
            plan(
                at("2026-12-07T06:00:00Z"),
                listOf(d),
                listOf(edited),
            )

        assertTrue(p.stale.isEmpty())
        assertEquals(at("2026-12-07T08:00:00Z"), p.rescheduled.single().scheduledAt)
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
        assertEquals(
            at("2026-12-07T08:00:00Z"),
            p.rearm.next
                .single()
                .scheduledAt,
        )
    }

    @Test
    fun `a dose outside the rule date window is stale`() {
        val upcoming = rule(start = LocalDate.of(2026, 12, 10))
        val d = dose(rule = upcoming, date = LocalDate.of(2026, 12, 7))
        val p = plan(at("2026-12-07T07:00:00Z"), listOf(d), listOf(upcoming))

        assertEquals(listOf(d), p.stale)
        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
    }

    @Test
    fun `a future terminal row moves the next alarm past that occurrence`() {
        for (status in listOf(DoseStatus.TAKEN, DoseStatus.SKIPPED, DoseStatus.MISSED)) {
            val terminal = dose(status = status)

            val p = plan(at("2026-12-07T06:00:00Z"), listOf(terminal))

            assertEquals(
                at("2026-12-08T07:00:00Z"),
                p.rearm.next
                    .single()
                    .scheduledAt,
            )
        }
    }

    // ---------------------------------------------------------------- G

    @Test
    fun `G1 a duplicate broadcast does not duplicate the ring`() {
        val d = dose()
        val now = at("2026-12-07T07:00:00Z")

        val first = plan(now, listOf(d))
        val second = plan(now, listOf(d))

        assertEquals(1, first.ring?.doses?.size)
        assertEquals(first.ring, second.ring)
        assertTrue(second.missed.isEmpty())
    }

    @Test
    fun `G2 a snooze alarm racing boot is idempotent`() {
        val d = dose(snoozedUntil = at("2026-12-07T07:30:00Z"))

        val before = plan(at("2026-12-07T07:00:00Z"), listOf(d))
        assertNull(before.ring)

        val atTarget = plan(at("2026-12-07T07:30:00Z"), listOf(d))
        val again = plan(at("2026-12-07T07:30:00Z"), listOf(d))

        assertEquals(listOf(d), atTarget.ring?.doses)
        assertEquals(1, again.ring?.doses?.size)
        assertTrue(again.stale.isEmpty())

        // A duplicate timeout while the dose is snoozed must not snooze it twice.
        assertEquals(
            TimeoutDecision.Ignored,
            AlarmPolicy.onTimeout(d, at("2026-12-07T07:00:00Z"), defaults),
        )
    }

    @Test
    fun `G3 a timezone change reschedules and preserves a future snooze`() {
        val now = at("2026-12-07T06:00:00Z")
        val madridDose =
            dose(
                scheduledAt = at("2026-12-07T07:00:00Z"),
                snoozedUntil = at("2026-12-07T09:00:00Z"),
            )
        val utc = ZoneId.of("UTC")

        val movedToUtc = AlarmPolicy.evaluate(now, utc, defaults, listOf(rule()), listOf(madridDose))
        assertEquals(
            listOf(RescheduledDose(madridDose, at("2026-12-07T08:00:00Z"))),
            movedToUtc.rescheduled,
        )
        assertTrue(movedToUtc.stale.isEmpty())
        assertNull(movedToUtc.ring)
        assertEquals(
            listOf(madridDose.copy(scheduledAt = at("2026-12-07T08:00:00Z"))),
            movedToUtc.rearm.snoozes,
        )
        assertEquals(
            at("2026-12-08T08:00:00Z"),
            movedToUtc.rearm.next
                .single()
                .scheduledAt,
        )

        val utcDose =
            dose(
                scheduledAt = at("2026-12-07T08:00:00Z"),
                snoozedUntil = at("2026-12-07T09:00:00Z"),
            )
        val movedToMadrid = AlarmPolicy.evaluate(now, zone, defaults, listOf(rule()), listOf(utcDose))
        assertEquals(
            listOf(RescheduledDose(utcDose, at("2026-12-07T07:00:00Z"))),
            movedToMadrid.rescheduled,
        )
        assertEquals(
            listOf(utcDose.copy(scheduledAt = at("2026-12-07T07:00:00Z"))),
            movedToMadrid.rearm.snoozes,
        )

        // At the snooze target the rescheduled dose rings; it is not dropped.
        val due =
            AlarmPolicy.evaluate(
                at("2026-12-07T09:00:00Z"),
                utc,
                defaults,
                listOf(rule()),
                listOf(madridDose),
            )
        assertEquals(
            listOf(madridDose.copy(scheduledAt = at("2026-12-07T08:00:00Z"))),
            due.ring?.doses,
        )
        assertEquals(
            at("2026-12-08T08:00:00Z"),
            due.rearm.next
                .single()
                .scheduledAt,
        )

        // West travel advances scheduledAt past the snooze target: the target
        // still rings, and the new occurrence is not armed a second time.
        val westDose =
            dose(
                scheduledAt = at("2026-12-07T07:00:00Z"),
                snoozedUntil = at("2026-12-07T07:30:00Z"),
            )
        val west =
            AlarmPolicy.evaluate(
                at("2026-12-07T07:40:00Z"),
                utc,
                defaults,
                listOf(rule()),
                listOf(westDose),
            )
        assertEquals(
            listOf(RescheduledDose(westDose, at("2026-12-07T08:00:00Z"))),
            west.rescheduled,
        )
        assertEquals(
            listOf(westDose.copy(scheduledAt = at("2026-12-07T08:00:00Z"))),
            west.ring?.doses,
        )
        assertTrue(west.rearm.snoozes.isEmpty())
        assertEquals(
            at("2026-12-08T08:00:00Z"),
            west.rearm.next
                .single()
                .scheduledAt,
        )

        // A timeout or manual snooze at 07:45 is after the 07:30 ring.
        assertEquals(
            TimeoutDecision.AutoSnooze(at("2026-12-07T07:55:00Z"), 0, 1),
            AlarmPolicy.onTimeout(westDose, at("2026-12-07T07:45:00Z"), defaults),
        )
        assertTrue(
            AlarmPolicy.onManualSnooze(
                westDose,
                at("2026-12-07T08:00:00Z"),
                at("2026-12-07T07:45:00Z"),
            ) is SnoozeDecision.Accepted,
        )

        // A moved normal occurrence inside grace still rings.
        val justDue =
            AlarmPolicy.evaluate(
                at("2026-12-07T08:05:00Z"),
                utc,
                defaults,
                listOf(rule()),
                listOf(dose(scheduledAt = at("2026-12-07T07:00:00Z"))),
            )
        assertEquals(
            listOf(RescheduledDose(dose(scheduledAt = at("2026-12-07T07:00:00Z")), at("2026-12-07T08:00:00Z"))),
            justDue.rescheduled,
        )
        assertEquals(
            listOf(dose(scheduledAt = at("2026-12-07T08:00:00Z"))),
            justDue.ring?.doses,
        )

        // A moved occurrence that is already beyond grace is missed, not rung.
        val late =
            AlarmPolicy.evaluate(
                at("2026-12-07T10:00:00Z"),
                utc,
                defaults,
                listOf(rule()),
                listOf(dose(scheduledAt = at("2026-12-07T07:00:00Z"))),
            )
        assertNull(late.ring)
        assertEquals(
            listOf(dose(scheduledAt = at("2026-12-07T08:00:00Z"))),
            late.missed,
        )
        assertEquals(
            at("2026-12-08T08:00:00Z"),
            late.rearm.next
                .single()
                .scheduledAt,
        )
    }

    @Test
    fun `G3 a due unsnoozed dose is not moved into the future by a zone change`() {
        val now = at("2026-12-18T23:05:00Z")
        val newYork = ZoneId.of("America/New_York")
        val midnightRule = rule(time = "00:00")
        val ringing =
            dose(
                date = LocalDate.of(2026, 12, 19),
                scheduledAt = at("2026-12-18T23:00:00Z"),
            )

        val p =
            AlarmPolicy.evaluate(
                now,
                newYork,
                defaults,
                listOf(midnightRule),
                listOf(ringing),
            )

        assertTrue(p.rescheduled.isEmpty())
        assertEquals(listOf(ringing), p.ring?.doses)
        assertEquals(
            at("2026-12-19T05:00:00Z"),
            p.rearm.next
                .single()
                .scheduledAt,
        )
    }

    // -------------------------------------------------------------- extras

    @Test
    fun `an empty input produces an empty plan`() {
        val p =
            AlarmPolicy.evaluate(
                at("2026-12-07T07:00:00Z"),
                zone,
                defaults,
                emptyList(),
                emptyList(),
            )

        assertNull(p.ring)
        assertTrue(p.missed.isEmpty())
        assertTrue(p.stale.isEmpty())
        assertTrue(p.rescheduled.isEmpty())
        assertTrue(p.rearm.next.isEmpty())
        assertTrue(p.rearm.snoozes.isEmpty())
    }

    @Test
    fun `invalid settings are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            AlarmSettings(autoSnoozeBaseMinutes = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AlarmSettings(graceMinutes = -1)
        }
    }

    @Test
    fun `RingGroup rejects empty or mixed instants`() {
        assertThrows(IllegalArgumentException::class.java) {
            RingGroup(at("2026-12-07T07:00:00Z"), emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            RingGroup(
                at("2026-12-07T07:00:00Z"),
                listOf(dose(scheduledAt = at("2026-12-07T08:00:00Z"))),
            )
        }
    }
}
