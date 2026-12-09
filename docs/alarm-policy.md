# Alarm & snooze policy

**Status:** Accepted · applies to every alarm-related PR
**Last updated:** 2026-12-08

This is the contract for how a scheduled dose becomes a ring, a snooze, a
notification, or history. The logic will be implemented as pure Kotlin
(`AlarmPolicy`) and tested case by case, so the Android glue (AlarmManager,
services, notifications) stays thin.

Any PR that changes alarm, snooze, missed-dose, boot or notification behaviour
**must**:

1. list the case IDs from [§7](#7-test-matrix) that it implements or changes,
2. name its tests after those IDs (e.g. `` `A1 on-time dose rings` ``),
3. update this document in the same PR if the contract changes.

---

## 1. Scope

In scope: due detection, grace window, supersession, manual snooze, automatic
snooze, missed doses, boot/process-death recovery, deduplication, simultaneous
doses, notification actions.

Out of scope (v1): multi-day backfill of missed doses, cloud sync, medical
advice, per-pill grace windows, OEM-specific battery-manager onboarding. See
[§10](#10-decisions-and-open-questions).

## 2. Glossary

| Term | Meaning |
|---|---|
| **Occurrence** | The instant a rule is scheduled for on a local date. |
| **Dose** | An occurrence plus state (pending, ringing, taken, skipped, missed). |
| **Due** | `scheduledAt <= now` (for a snoozed dose, `snoozedUntil <= now`). |
| **Grace** | Window after `scheduledAt` in which a normal dose may still ring. Default 60 min. |
| **Supersede** | A newer due dose cancels an older pending reminder. |
| **Manual snooze** | The user chose a delay or a target time. |
| **Auto snooze** | The ring timed out with no interaction. |
| **Missed** | Terminal state: never rings again. |

## 3. Invariants

1. **At most one active ring.** A second alarm while one is ringing merges into
   the active ring; it never starts a second sound or full-screen screen.
2. **Missed is terminal.** A dose that has been downgraded to a notification
   never rings again — not on reboot, not on a timezone change, not on retry.
3. **A snoozed dose always rings again**, unless it is superseded. It is never
   silently discarded.
4. **The app never decides for the user.** Only user actions produce TAKEN or
   SKIPPED. The app only produces PENDING, RINGING (transient) or MISSED.
5. **History is immutable.** Editing a rule never rewrites past doses.
6. **Alarm decisions are pure.** `AlarmPolicy` takes data + `now` + settings and
   returns an action; it has no Android, no clock and no I/O.
7. **Deduplication is structural.** One dose per `(ruleId, localDate)`;
   duplicate broadcasts and boot catch-up are no-ops.

## 4. Rules

### R1 — Initial due

A normal dose (not snoozed) is ringable when:

```
scheduledAt <= now  and  now - scheduledAt <= grace
```

- Grace is **inclusive**: `lateBy == grace` rings.
- Beyond grace → `MISSED` + notification; no ring.
- A disabled rule, or a date outside `startDate..endDate`, is never due.

### R2 — Supersession

When a dose becomes due (`scheduledAt <= now`), it supersedes every older dose
that is still pending or snoozed, **regardless of that older dose's snooze
time**.

- The older dose is cancelled (ring stopped, snooze alarm cancelled), marked
  `MISSED`, and a missed notification is posted.
- The newer dose then rings according to its own state: R1 if it is a normal
  dose, R4 if it is itself snoozed.
- This applies even if the newer dose is itself beyond grace: in that case no
  dose rings and all due doses are missed.
- Comparison is by `scheduledAt`. Two doses with the same `scheduledAt` do not
  supersede each other; they form one ring group (R3).

### R3 — Ring groups

Doses with the same `scheduledAt` (same local date and time) ring together:

- one sound, one full-screen screen or notification,
- the ring screen lists every dose in the group with its own action.

The policy returns a **group**, not a single dose.

### R4 — Manual snooze

Triggered by "Snooze 10 min" (default, configurable) or "Snooze until…".

- Target must be strictly after `now`; otherwise reject it.
- Re-rings at exactly the chosen time.
- **No cap** and no backoff.
- **Resets `autoSnoozeCount` to 0.**
- Does not count as an automatic attempt.
- A target before the dose's effective due time is rejected.
- Still subject to supersession (R2).
- If the target crosses a later dose, the UI warns that the later dose will
  replace this reminder; the policy then applies R2 at that later dose.

### R5 — Automatic snooze

Triggered by the ring timing out with no interaction.

The ring sounds for `ringTimeoutSeconds` (default **15 min**, configurable
10–30) before the timeout. The total reminder window is the ring time plus the
snooze ladder; with the defaults below it spans roughly **3 h 45 min** from the
scheduled time.

| Timeout | Next auto-snooze |
|---|---|
| 1 | +10 min |
| 2 | +20 min |
| 3 | +40 min |
| 4 | +80 min |
| 5 | no ring → `MISSED` + notification |

- Delay is measured from the timeout, not from `scheduledAt`.
- `autoSnoozeCount` is persisted per dose.
- At 4 attempts the sequence ends; the 5th timeout converts to a notification.
- After the cap the dose never rings again.
- Manual snoozes do not consume automatic attempts.
- A timeout that arrives while `snoozedUntil` is still in the future is ignored
  (a duplicate timeout); it must not double-snooze.

**Why 15 min?** Platform alarm defaults for continuous ringing cluster at
5–15 min (Pixel Clock silences after 10 by default; iOS totals ~15 min in short
bursts with auto-snoozes). A 30-minute continuous ring sits at the extreme end
and is disruptive; the snooze ladder, not the ring length, is what covers a long
interruption.

### R6 — Missed doses

- Terminal, never rings.
- Notification offers **Taken late** and **Skip**; acting on it writes TAKEN or
  SKIPPED and dismisses the notification.
- Dismissing the notification without acting leaves the dose `MISSED`; it is
  **not re-posted** on boot or app start.
- Multiple missed doses use one notification per dose with a shared notification
  group and per-dose actions; a single summary with bulk actions is deliberately
  not used because it could rewrite history. A compact summary is deferred.

### R7 — Boot and process death

On boot, app update, time set, or timezone change:

1. Read all non-terminal doses and all enabled rules.
2. For each rule, `Schedule.previousOccurrence(now)` identifies the most recent
   expected occurrence **within its 8-day recent-lookback window**. Ensure its
   dose row exists. If the row exists but the occurrence moved in the current
   zone, reschedule it preserving `snoozedUntil` and `autoSnoozeCount`; a future
   snooze is never dropped.
3. Apply R1/R2 to the resulting due set: newest due wins; older due doses become
   missed.
4. Restore any `snoozedUntil` in the future by re-arming its alarm.
5. A `snoozedUntil` in the past is due; it rings per R4 unless superseded.
6. Re-arm the next occurrence for every rule.

Every step is idempotent.

Boot catch-up runs from `BootReceiver` (boot, time set, timezone, package
replace, exact-alarm permission) and from the user-open path in
`MainActivity`. It deliberately does not run from `Application.onCreate`:
an alarm-delivered process start would otherwise materialize doses and post a
fallback while `onAlarm` is starting the ring. Only a fresh `MainActivity`
create runs it; a configuration-change recreation does not repeat the
catch-up.

### R8 — Rule lifecycle

- Disabled or deleted rule: cancel its alarms and outstanding snoozes, and
  delete its `PENDING` dose rows. Terminal history is kept.
- Editing a rule's time: future occurrences use the new time. Delete the
  rule's `PENDING` dose rows so the schedule is recomputed; terminal history
  keeps its `scheduledAt`. No missed notification is posted for a cancelled
  pending dose.
- A timezone move is **not** a rule edit: pending doses are rescheduled, not
  deleted, so a future snooze survives (G3).
- Schedule edits go through `ScheduleEditor`: it writes through the repository
  and then runs one reconcile (`AlarmRuntime.onScheduleChanged`: refresh,
  evaluate, re-arm), so a new rule is armed and a removed or disabled rule is
  cancelled immediately. The reconcile deliberately does not run the boot
  materialization loop.
- `AlarmPolicy` reports a pending dose as **stale** when its rule is gone,
  disabled, or outside its date window. A user edit is handled by the
  repository (`savePill` deletes that rule's `PENDING` rows), so the policy
  never sees an edit-only mismatch. It reports a zone move as
  **rescheduled**. Stale doses never ring and are not missed; rescheduled doses
  are evaluated at their new instant.

### R9 — Deduplication

- Unique `(ruleId, localDate)`.
- A duplicate alarm broadcast, or a boot catch-up racing a fire, must not create
  a second dose or a second ring; it is a no-op.
- A duplicate timeout while `snoozedUntil` is in the future is ignored, and
  auto-snooze persistence is compare-and-set on the observed
  `autoSnoozeCount`, so two timeout handlers cannot double-increment.
- Ringing is idempotent. The active ring session owns the dose set and exactly
  one deadline: a duplicate start with the same ids keeps the original
  deadline, a second alarm with new ids merges into the same ring, and
  end/timeout/action clears the session (H3).

### R10 — Notification boundary

- Ringing notification: ongoing, high importance, actions Taken / Snooze
  (default duration) / Skip. Android 14+ allows the user to swipe ongoing
  notifications; the delete intent treats that as a timeout (auto-snooze or
  missed), so audio cannot keep running without a state change. The "Snooze
  until…" picker is ring-screen UI and is not implemented yet.
- Notification id 42 has one owner: the ring service while it runs. A runtime
  pass (for example a time or timezone change that no longer plans a ring) must
  not cancel it while the session is active; the service's own timeout,
  end/action paths and `onDestroy` cancel it. The notification fallback is
  replaced by the service when it starts. If `startForeground` is rejected,
  the asynchronous fallback owns id 42, so the stopping service's `onDestroy`
  must not cancel it.
- Missed notification: normal importance, dismissible, actions Taken late /
  Skip; never re-posts.
- Notification actions call the same policy decisions as the ring screen.

## 5. State machine

```
               ┌──────── manual/auto snooze ────────┐
               ▼                                    │
PENDING ──ring──▶ RINGING ──taken──────▶ TAKEN      │
   │                  ├─────skip───────▶ SKIPPED    │
   │                  └──timeout───────▶ PENDING ───┘
   │                                      (auto cap → MISSED)
   │
   ├── beyond grace ────────────────────▶ MISSED ──▶ TAKEN / SKIPPED
   └── superseded by a newer due dose ──▶ MISSED
```

`MISSED` has no outgoing edge to `PENDING` or `RINGING`.

## 6. Data model

```kotlin
enum class DoseStatus { PENDING, TAKEN, SKIPPED, MISSED }

data class Dose(
    val id: Long,
    val ruleId: Long,
    val pillId: Long,
    val localDate: LocalDate,
    val scheduledAt: Instant,
    val status: DoseStatus,
    val actedAt: Instant?,
    val snoozedUntil: Instant?,   // null unless snoozed
    val autoSnoozeCount: Int,     // policy cap (default 4), reset by manual snooze
    val snoozeCount: Int,         // total, for history
)
```

`AlarmSettings` (global for v1):

| Setting | Default |
|---|---|
| `graceMinutes` | 60 |
| `ringTimeoutSeconds` | 900 |
| `defaultSnoozeMinutes` | 10 |
| `autoSnoozeBaseMinutes` | 10 |
| `autoSnoozeMax` | 4 |

Storage: one row per `(ruleId, localDate)`, unique index. `snoozedUntil` and
`autoSnoozeCount` must survive process death and reboot. Schema, indexes,
migration and backup policy: [persistence.md](persistence.md).

### 6.1 Policy plan

`AlarmPolicy.evaluate` returns:

| Field | Meaning |
|---|---|
| `ring` | ringable subset of the newest due instant, one group |
| `missed` | valid doses that must become `MISSED` (superseded or beyond grace) |
| `stale` | pending rows for a gone/disabled rule or a closed date window; delete them, never ring or notify |
| `rescheduled` | pending rows moved by a timezone change; update `scheduled_at`, preserving snooze/count |
| `rearm.next` | next occurrence per enabled rule |
| `rearm.snoozes` | future `snoozedUntil` rows, excluding anything missed |

A `scheduledAt` mismatch is a zone move and becomes `rescheduled` (G3). The
repository deletes `PENDING` rows on a schedule edit (R8/P7) and `onAlarm`
ignores an alarm whose `scheduledAt` no longer matches the rule, so the policy
has no edit signal and needs none. Schedule edits are reconciled immediately by
`ScheduleEditor` after the write. `rescheduled` is a data update, not an alarm;
`rearm.next` is the alarm.

When `Snapshot.corruptRows > 0`, the runtime pauses destructive `stale` cleanup
only for `Snapshot.suspectRuleIds()`: the corrupt rule, or every rule of a
corrupt pill. A corrupt row whose owner cannot be read makes that set null and
the runtime skips all stale cleanup (fail safe). Unrelated stale doses are still
deleted and their snoozes cancelled; terminal history is never touched, and
reschedule, missed marking, ring and re-arm still run. Details:
[persistence.md](persistence.md).

## 7. Test matrix

Every case below becomes a JVM test against `AlarmPolicy`, except H (Android
wiring, instrumentation/manual) and the rows annotated with a repository or
runtime owner. Tests are named after the ID.

### A — Due, grace, supersession

| ID | Given / when | Then |
|---|---|---|
| A1 | dose due now | rings |
| A2 | 7 min late, grace 60 | rings |
| A3 | `lateBy == grace` | rings (inclusive) |
| A4 | `lateBy == grace + 1` | missed, no ring |
| A5 | 4 h late, no newer dose | missed, no ring |
| A6 | 4 h late, newer dose also due | newer rings, older missed |
| A6b | both due doses are beyond grace | no ring, both missed |
| A7 | two doses, same `scheduledAt` | one ring group |
| A8 | older dose snoozed, newer dose becomes due | snooze cancelled, older missed, newer rings |

### B — Manual snooze

| ID | Given / when | Then |
|---|---|---|
| B1 | snooze 10 min | rings at +10 |
| B2 | snooze until 14:00 | rings at 14:00 |
| B3 | snooze until a past time | rejected |
| B4 | 10 manual snoozes in a row | still rings; never capped |
| B5 | manual snooze after 3 auto-snoozes | `autoSnoozeCount` resets to 0 (repository P3) |
| B6 | timeout after a manual snooze | auto sequence starts at +10 (C6) |
| B7 | manual snooze while ringing | ring stops, alarm scheduled (B1 + runtime) |

### C — Automatic snooze

| ID | Given / when | Then |
|---|---|---|
| C1 | first timeout | +10 |
| C2 | timeouts 2–4 | +20, +40, +80 |
| C3 | fifth timeout | `MISSED`; notification is runtime |
| C4 | after the cap | never rings again |
| C5 | intervals | measured from timeout, not `scheduledAt` |
| C6 | manual snoozes interleaved | do not consume automatic attempts |
| C7 | timeout while `snoozedUntil` is still future | ignored, no double-snooze |
| C8 | `autoSnoozeCount` above the cap | `MISSED`, never rings |
| C9 | timeout on a terminal dose | ignored |
| C10 | timeout before the effective due time | ignored |

### D — Missed terminal

| ID | Given / when | Then |
|---|---|---|
| D1 | missed dose on boot | no ring |
| D2 | missed dose on boot | policy reports no new missed; notification is runtime |
| D3 | user taps Taken late | policy `Apply`; TAKEN + dismissal are runtime |
| D4 | user taps Skip | policy `Apply`; SKIPPED + dismissal are runtime |
| D5 | notification dismissed without acting | policy `Ignore`; stays MISSED, no re-post (runtime) |

### E — Boot / process death

| ID | Given / when | Then |
|---|---|---|
| E1 | boot, runtime ensured the due row, within grace | policy rings |
| E2 | boot, runtime ensured the due row, beyond grace | policy misses |
| E3 | boot, dose row already exists | one ring group, no duplicate decision |
| E4 | boot, `snoozedUntil` in the future | re-armed |
| E5 | boot, `snoozedUntil` in the past, no newer dose | rings |
| E6 | two boots in a row | no duplicate ring |
| E7 | DST spring-forward gap | rings at the shifted instant |
| E8 | DST fall-back overlap | rings once at the earlier offset |
| E9 | midnight occurrence | rings at the start of the day |
| E10 | leap-day occurrence | rings |
| E11 | year-boundary occurrence | rings |

### F — Rule lifecycle

| ID | Given / when | Then |
|---|---|---|
| F1 | rule disabled | policy marks stale; alarm cancellation is runtime/repository |
| F2 | pill/rule deleted | policy marks stale; alarm/snooze cancellation is runtime/repository |
| F3 | rule time edited with a pending dose | repository drops the pending row on the edit (P7); the policy never sees it. A mismatch without an edit signal is a zone move (G3) |

### G — Races and duplicates

| ID | Given / when | Then |
|---|---|---|
| G1 | duplicate alarm broadcast | one ring group; row uniqueness is P2 |
| G2 | snooze alarm and boot catch-up race | idempotent |
| G3 | timezone change | pending rows are `rescheduled` (snooze/count preserved); no double fire |

### H — Android wiring (not pure)

The foundation lives in `app/src/main/java/es/ishigooka/iforgor/alarm/`.
Device/instrumentation verification is still pending; do not read the H rows as
unit-tested. The manual matrix is
[`docs/runtime-verification.md`](runtime-verification.md); it has not been run
on a device yet, and H1–H8 are explicitly deferred to the device-verification
follow-up described there.

| ID | Given / when | Then |
|---|---|---|
| H1 | notification action | same decision as ring screen |
| H2 | ring timeout | audio stopped, partial wakelock released, then auto-snooze |
| H3 | second alarm while ringing | merged into the active ring |
| H4 | per-pill ring style | full-screen vs notification |
| H5 | several missed doses | visually grouped, per-dose notifications with per-dose Taken late/Skip; no bulk action |
| H6 | boot/permission fallback (no FGS) | dismissible notification with actions and an AlarmManager timeout that auto-snoozes or marks missed |

## 8. PR plan

| PR | Scope | Must cover |
|---|---|---|
| Persistence: schema | DDL, indexes, WAL, migration and backup policy | P6, P10, P27 |
| Persistence: repository | pills/rules/doses, transactions, state machine | P1–P5, P7, P8, P11–P24, P28, P29, P31 |
| Persistence: settings | typed alarm settings | P9, P25 |
| `AlarmPolicy` | pure logic + tests | A1–A8, B1–B4, C1–C10, D1–D5, E1–E11, F1–F3, G1–G3; B5 is P3, B6 is C6, B7 is B1 + runtime |
| Domain invariants | minute precision and model guards | P26, P30 |
| Android wiring | AlarmManager, boot receiver, ring service, notifications | H1–H6 foundation; device verification is a follow-up PR (`docs/runtime-verification.md`) |
| Ring lifecycle hardening | one ring session/deadline, FGS guard, prepared-only player, notification ownership, onBoot move | R9, R10, H2, H3, H6 |
| Schedule edit reconcile | write-then-reconcile seam, `onScheduleChanged`, remove dead `changedRuleIds` | R8, F3 |
| Corrupt row scope | attribute corrupt rows to a rule/pill, scope stale cleanup, fail-safe fallback | P28 |
| Batch dose plan | one transaction per policy pass, one published snapshot, transactional `ensureDoses` | P29 |
| Ring/snooze UI | ring screen, snooze sheet, time picker, settings | B1–B3, B7 |

Persistence-specific cases:

| ID | Case |
|---|---|
| P1 | pill + rules + day overrides round-trip |
| P2 | unique `(ruleId, localDate)` rejects duplicates |
| P3 | `snoozedUntil` / `autoSnoozeCount` round-trip |
| P4 | deleting a rule keeps dose history |
| P5 | `savePill` is transactional (pill + rules + overrides) |
| P6 | schema version 2 is reported by the helper |
| P7 | rule time edit drops `PENDING` doses, keeps terminal history |
| P8 | deleting a pill drops `PENDING` doses, cascades rules, keeps terminal history |
| P9 | settings round-trip and survive a new instance |
| P10 | schema upgrade fails loudly instead of dropping data |
| P11 | SQL metacharacters in user text are stored as data |
| P12 | disabling a rule drops `PENDING` doses, keeps terminal history |
| P13 | terminal transitions are rejected; late actions from `MISSED` are allowed |
| P14 | `clearSnooze`, `pendingDoses`, `dosesBetween` contracts |
| P15 | `ensureDose` returns null for a deleted rule and refreshes existing rows |
| P16 | data survives closing and reopening the database |
| P17 | null optional fields round-trip; updates keep the id |
| P18 | snooze target must be in the future |
| P19 | concurrent snoozes do not lose increments |
| P20 | auto snooze is compare-and-set on the observed count |
| P21 | rescheduling preserves status, snooze and counts |
| P22 | an `AutoSnooze` decision feeds the repository compare-and-set |
| P23 | a rule cannot be reassigned from another pill |
| P24 | duplicate rule ids are rejected |
| P25 | settings bounds are shared and corrupted values clamp |
| P26 | rule times must be minute precision |
| P27 | schema v1 to v2 adds the scheduled index |
| P28 | corrupt rows are skipped and counted |
| P29 | `ensureDoses` materializes a batch in one pass |
| P30 | pill and dose invariants |
| P31 | `deletePendingDose` removes only pending rows |

## 9. Definition of done for an alarm PR

- [ ] Every implemented **pure/persistence** case has a test whose name starts with its ID. H1–H5 are device-verified in the follow-up PR, not claimed by this foundation PR.
- [ ] The PR description lists the case IDs and any IDs intentionally not covered.
- [ ] No policy logic lives in `BroadcastReceiver`, `Service` or `Activity`.
- [ ] This document is updated if a rule or boundary changed.
- [ ] `./gradlew lintDebug testDebugUnitTest assembleDebug` passes.

## 10. Decisions and open questions

| ID | Question | Decision / proposal |
|---|---|---|
| O1 | Rule time edited while a dose is pending | **Resolved:** delete that rule's `PENDING` rows, keep terminal history, no missed notification (R8) |
| O2 | Disabled/deleted rule with an outstanding pending dose | **Resolved:** delete `PENDING` rows, keep terminal history (R8) |
| O3 | Multi-day phone-off gap | No backfill in v1; show the gap honestly. Revisit with history UX |
| O4 | Two pills at the same time, actions | One ring group; the ring screen gives each pill its own Taken action |
| O5 | Force-stop by the user | Android cancels alarms; nothing can ring until the app runs again. Document, do not work around |

## 11. References

- Alarms and exact alarms — https://developer.android.com/develop/background-work/services/alarms
- Doze and app standby — https://developer.android.com/training/monitoring-device-state/doze-standby
- Notifications — https://developer.android.com/develop/ui/views/notifications
- Boot completed — https://developer.android.com/reference/android/content/Intent#ACTION_BOOT_COMPLETED
- Prior art / review guidance: `android-workmanager-notifications` skill from
  https://github.com/krutikJain/android-agent-skills
- Ring-duration defaults — https://alarmify.com/fr/how-to/how-long-should-alarm-ring/
  and https://www.itechguides.com/22-new-tricks-for-your-google-pixel-clock-app/
