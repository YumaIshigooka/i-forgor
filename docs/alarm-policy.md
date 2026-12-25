# Alarm & snooze policy

**Status:** Accepted · applies to every alarm-related PR
**Last updated:** 2026-12-19

This is the contract for how a scheduled dose becomes a ring, a snooze, a
notification, or history. The logic is implemented as pure Kotlin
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
- full-screen wins if any pill in the group asks for it,
- the sound is the first custom sound by ascending pill id, so a merged ring is
  deterministic; with none, the system alarm sound plays,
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
- The tray is derived from persistence: every reconcile keeps a missed
  notification only while the full dose table still contains its id as
  `MISSED` (P13). Deleting the row removes the notification on the next pass;
  process death or a failed reconcile cannot strand it. Notifications carry
  their dose id, with an invertible id fallback for older posts.
- Multiple missed doses use one notification per dose with a shared notification
  group and per-dose actions; a single summary with bulk actions is deliberately
  not used because it could rewrite history. A compact summary is deferred.

### R7 — Boot and process death

On boot, app update, time set, or timezone change:

1. Read all non-terminal doses and all enabled rules.
2. For each rule, `Schedule.previousOccurrence(now)` identifies the most recent
   expected occurrence **within its 8-day recent-lookback window**. Ensure its
   dose row exists, unless the rule already has a live dose on or after that
   local date: a zone move across a local-date boundary must not backfill a
   second row behind the existing one. A future terminal row that matches the
   current zone's occurrence is a later slot the user already resolved; it does
   not suppress an earlier missed dose. This is decided by the shared
   `OccurrenceResolver`, the same module that resolves Today, the widget and the
   next alarm. A newly saved rule with no explicit course start begins at its
   first upcoming occurrence, so boot catch-up cannot invent history for a day
   before the rule existed. The repository's rule-writing seam applies that
   boundary to every new rule; the editor form is not the owner of the policy.
   If the row exists but the occurrence moved in the current zone, reschedule
   it preserving `snoozedUntil` and
   `autoSnoozeCount`; a future snooze is never dropped. A normal (unsnoozed)
   dose that is already due keeps its due instant when the move would put its
   occurrence in the future, so a live ring still times out against it.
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
catch-up. `BootReceiver` refreshes the widget after that pass; the widget
provider owns only launcher updates and its once-daily refresh.

### R8 — Rule lifecycle

- Disabled or deleted rule: cancel its alarms and outstanding snoozes, and
  delete its `PENDING` dose rows. Terminal history is kept.
- Editing a rule's time: future occurrences use the new time. Delete the
  rule's `PENDING` dose rows so the schedule is recomputed; terminal history
  keeps its `scheduledAt`. No missed notification is posted for a cancelled
  pending dose.
- A timezone move is **not** a rule edit: pending doses are rescheduled, not
  deleted, so a future snooze survives (G3). The exception is an unsnoozed
  dose that is already due: it stays at its due instant if the new zone would
  move its local-date occurrence into the future, because the occurrence has
  already happened and may still be ringing (H8).
- Schedule edits go through `ScheduleEditor`: it writes through the repository
  and then runs one reconcile (`AlarmRuntime.onScheduleChanged`: refresh,
  evaluate, re-arm), so a new rule is armed and a removed or disabled rule is
  cancelled immediately. The reconcile deliberately does not run the boot
  materialization loop.
- Deleting a pill keeps terminal history and archives the pill name on it by
  default (P8); a second explicit choice removes all dose rows. Both choices
  use the same one-reconcile write path. There is no second reconciler method
  or in-memory id list: the next pass derives notification and ring cleanup
  from rows.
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
  (default duration) / Skip. The ring service posts the ring notification
  itself as its first foreground notification, so a permitted full-screen
  intent is on the initial post; updating a notification that is already
  posted does not trigger a full-screen launch. The ring notification must not
  be marked silent: the custom-sound ring channel already disables sound and
  vibration, and `setSilent(true)` gives the notification a suppressive group
  alert behavior, which makes Android 14/15 decline the full-screen and
  heads-up launch even when the full-screen intent and permission are present.
  The system-sound fallback channel remains audible. Android 14+ allows the
  user to swipe ongoing notifications; the delete intent treats that as a timeout
  (auto-snooze or missed), so audio cannot keep running without a state
  change. The "Snooze until…" picker is ring-screen UI and is not implemented
  yet.
- Notification id 42 has one owner: the ring service while it runs. A runtime
  pass (for example a time or timezone change that no longer plans a ring) must
  not cancel it while the session is active; the service's own timeout,
  end/action paths and `onDestroy` cancel it. The notification fallback is
  replaced by the service when it starts. If `startForeground` is rejected,
  the asynchronous fallback owns id 42, so the stopping service's `onDestroy`
  must not cancel it.
- A live ring session whose covered row is gone or terminal is torn down on
  the next reconcile. A time/zone pass that merely omits a still-pending ring
  from its plan leaves it running (H8). Snooze and ring-timeout alarms are
  one-shot and re-evaluate current state when delivered.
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
| `rearm.next` | next occurrence per enabled rule without a terminal row |
| `rearm.snoozes` | future `snoozedUntil` rows, excluding anything missed |

A `scheduledAt` mismatch is a zone move and becomes `rescheduled` (G3). The
repository deletes `PENDING` rows on a schedule edit (R8/P7) and `onAlarm`
ignores an alarm whose `scheduledAt` no longer matches the rule, so the policy
has no edit signal and needs none. Schedule edits are reconciled immediately by
`ScheduleEditor` after the write. `rescheduled` is a data update, not an alarm;
`rearm.next` is the alarm. The same resolver skips a date with a terminal row
when choosing that alarm, so taking or skipping a future occurrence moves the
alarm to the next slot instead of leaving a dead wake-up.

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
| D6 | missed row deleted or replaced while its notification is posted | next reconcile removes the notification; an aged-out row keeps it (P13) |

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
| G3 | timezone change | pending rows are `rescheduled` (snooze/count preserved), except an unsnoozed due row that would move into the future; no double fire; catch-up across a local-date boundary creates no second row for the rule |

### H — Android wiring (not pure)

The foundation lives in `app/src/main/java/es/ishigooka/iforgor/alarm/`. The H
rows are **not unit tests**: the foundation is wired but no H row has a device
result yet, so none of them may be read as verified. The authoritative, runnable
matrix — including H6–H8 — is
[`docs/runtime-verification.md`](runtime-verification.md); the
device-verification PR is §8.2 step 9.

| ID | Given / when | Then |
|---|---|---|
| H1 | notification action | same decision as ring screen |
| H2 | ring timeout | audio stopped, partial wakelock released, then auto-snooze |
| H3 | second alarm while ringing | merged into the active ring |
| H4 | per-pill ring style | full-screen vs notification |
| H5 | several missed doses | visually grouped, per-dose notifications with per-dose Taken late/Skip; no bulk action |
| H6 | boot/permission fallback (no FGS) | dismissible notification with actions and an AlarmManager timeout that auto-snoozes or marks missed |
| H7 | `startForeground` rejected (e.g. a boot-receiver start on API 35) | no crash; fallback notification 42 with actions and an AlarmManager timeout |
| H8 | system time/timezone change while ringing | audio and notification 42 keep running until end/timeout/action; the catch-up pass does not cancel them |
| H9 | covered dose row deleted while a ring session is active | next reconcile tears down the ring, its notification and timeout |

## 8. PR plan

§8.1 records what has shipped; §8.2 is the remaining sequence. Each step of §8.2
is one PR and the step order is the dependency order — do not start a step
before the steps it depends on are merged. A step that outgrows its scope is
split and stacked, not merged wide.

### 8.1 Delivered

| Area | PRs | What landed |
|---|---|---|
| Identity, build, CI | #1–#3, #13, #15, #20 | app identity and the API 26 floor, dependency refresh, format/lint/test/release gate in CI, grouped Dependabot, template cleanup |
| Domain and contract | #5, #6, #10, #11 | DST-safe schedule engine, the R1–R10 contract, the testing standard, pure `AlarmPolicy` |
| Persistence | #7–#9, #12, #14, #23/#27, #24/#28 | schema v2, repository and settings store, rule-ownership and minute-precision guards, corrupt-row tolerance, cleanup scoped to implicated rules, one dose plan per policy pass |
| Android runtime | #16, #17, #19, #21, #25 | AlarmManager/boot/ring/notification wiring, per-dose notification identity, one ring owner, startup/fallback/sound hardening |
| Ring surface | #18, #22/#26 | full-screen ring screen; write-then-reconcile schedule seam (R8, F3) |
| Schedule UI | #31 | pill list from the published snapshot; editor for name, strength, notes, units, active and multiple daily times; delete confirmation; inline permission card |
| Schedule details | #32 | per-weekday custom times and optional course window in the editor; one `CourseWindow` predicate shared with `Schedule` |
| Ring completion | #33 | snooze-until picker with the R4 crossing warning; per-pill ring style and sound in the editor (H4) |
| Settings | #34 | settings screen over `AlarmSettings` (grace, ring duration, snooze defaults, auto-snooze limit); save persists and re-arms through `AlarmRuntime.updateSettings` under the entry mutex |
| Today & history | #35 | all of today’s scheduled pills, with future occurrences projected as Upcoming and actionable in-app; per-row Taken/Skip/Snooze for real doses, Taken late/Skip for missed, day-grouped history from the snapshot window with counted gaps (O3) |
| Daily agenda | #57 | main screen becomes today’s occurrence agenda from the Today read model: chronological rows, one per reminder time, per-occurrence Take/Taken with taken rows outlined, a Pills not due today section, row taps into the shared editor, and Delete moved below Save in the editor |
| Snapshot retention | #38 | 30-day terminal-dose window in the snapshot; pending/snoozed always loaded; one windowed read per write; aged missed notifications still act on the row |
| Widget | #39 | RemoteViews home-screen widget (O8): next two unresolved/upcoming items — overdue and today-missed doses first, then scheduled occurrences — with a Taken action through the shared action broadcast; one `DoseActionIntents` owner for PendingIntent identity; loading/empty/error states, absolute date+time labels, one row template; updates from snapshot emissions, BootReceiver-owned boot/time reconciliation and one local-midnight refresh; no polling |
| Export / import | #40 | Versioned JSON through SAF `CreateDocument`/`OpenDocument` (O9): full readable database (pills, rules, overrides and every dose, not the snapshot window) plus settings; custom ring sounds are device-local and omitted; the restore envelope bounds ids, dates and text, drops custom sound paths and requires a rule for every PENDING dose; export reports skipped rows; the file is size-bounded, strict-UTF-8 and validated before confirmation; a confirmed import is non-cancellable, replaces every row in one transaction, restores settings on failure (reporting a failed restore), clears old alarms/notifications and re-arms; O10 records the remaining two-store process-death window; no network or storage permission |
| Instrumented tests | #41 | `androidTest` source set: real-container Compose tests for the editor, ring screen, settings and permission card; notification action/grouping, permission and full-screen mapping, AlarmManager registration and AlarmReceiver delivery; the normal gate compiles the instrumented APK and an optional manual API 35 emulator job runs it; H1–H8 remain manual and the emulator run is recorded in `docs/runtime-verification.md` |

### 8.2 Remaining

**MVP scope (2026-12-20):** Android 15 / API 35 only; verification on other API levels is deferred until after the MVP.

| Step | PR | Scope | Depends on | Must cover |
|---|---|---|---|---|
| 9 | `verify/device` | Run H1–H8 and the permission/lifecycle checklist on API 26/33/34/35/37 and record device, API and outcome in `docs/runtime-verification.md`; findings become follow-up PRs. | 8 | every H row, including the alarm-caused-start and zone-change races |
| 10 | `release` | Distribution readiness: LICENSE, signing with the keystore outside the repo, versioning (already environment-driven), privacy statement and store text. | 9 | a signed release build from CI secrets; the README licence statement replaced |

### 8.3 Persistence case IDs

| ID | Case |
|---|---|
| P1 | pill + rules + day overrides round-trip |
| P2 | unique `(ruleId, localDate)` rejects duplicates |
| P3 | `snoozedUntil` / `autoSnoozeCount` round-trip |
| P4 | deleting a rule keeps dose history |
| P5 | `savePill` is transactional (pill + rules + overrides) |
| P6 | schema version 3 is reported by the helper |
| P7 | rule time edit drops `PENDING` doses, keeps terminal history |
| P8 | deleting a pill drops `PENDING` doses, cascades rules, keeps terminal history with the archived pill name; the explicit delete-history choice removes every dose |
| P9 | settings round-trip and survive a new instance |
| P10 | schema upgrade fails loudly instead of dropping data |
| P11 | SQL metacharacters in user text are stored as data |
| P12 | disabling a rule drops `PENDING` doses, keeps terminal history |
| P13 | terminal transitions are rejected; late actions from `MISSED` are allowed |
| P14 | `clearSnooze`, `pendingDoses`, `dayRange` contracts |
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
| P27 | schema v1 to v3 adds the scheduled index and archived pill name |
| P28 | corrupt rows are skipped and counted |
| P29 | `ensureDoses` materializes a batch in one pass |
| P30 | pill and dose invariants |
| P31 | `deletePendingDose` removes only pending rows |
| P32 | backup JSON round-trips every restorable field, including hostile text |
| P33 | older, newer, missing and non-integer backup versions are rejected |
| P34 | malformed, unknown-format and invalid-value backups are rejected before confirmation |
| P35 | a backup includes terminal dose history outside the snapshot window |
| P36 | a database backup round-trips into a fresh database and survives reopen |
| P37 | an import replaces all local pills, rules and doses |
| P38 | a failed import transaction leaves the old data and settings intact |
| P39 | invalid backup graphs (duplicate ids, missing pill, duplicate rule/date, wrong owner) are rejected |
| P40 | oversized backup text is rejected before parsing |
| P41 | an import applies settings, clears old notifications and re-arms the imported rules |
| P42 | an import is not applied until the user confirms; cancelling leaves local data untouched |
| P43 | the restore envelope bounds ids, instants, dates, course windows and text, and drops custom sound paths |
| P44 | a PENDING dose requires its rule; terminal history may outlive a rule; an archived name requires a terminal dose and a deleted pill |
| P45 | export clears custom sounds and reports unreadable or unrepresentable rows as skipped |
| P46 | controller → runtime → repository export/import round-trip with only the file seam faked |
| P47 | a confirmed import completes even when its caller is cancelled |
| P48 | an import cancels a fallback ring timeout that belongs to the previous data |
| P49 | a pill name above the backup text limit is rejected at the write boundary |

### 8.4 Not planned for v0.x

- Accounts, cloud sync and any network transport (the app has no `INTERNET` permission).
- Analytics, crash upload and ads.
- WorkManager for exact medication alarms; `AlarmManager` stays the scheduler.
- Room, Hilt and a multi-module split (see `docs/persistence.md` for the Room trade-off).
- Direct Boot; alarms are restored after the first unlock. Revisit only if alarm-before-unlock becomes a requirement.
- Interval cadences (for example every 2 days). The scheduler is daily (with per-weekday time overrides) plus a course window; an every-N-days rule would need a persisted interval, schedule/backup support and editor UX. Recorded during the daily-agenda redesign as a future upgrade, not part of that change.

### 8.5 Rules for this table

- One PR per step. Update this table in the PR that changes it, not in a later one.
- New behaviour gets a case ID in §7 (alarm policy) or §8.3 (persistence) before it gets a UI, and the PR description lists the IDs.
- UI PRs keep policy decisions out of `BroadcastReceiver`, `Service`, `Activity` and composables.
- A device claim needs a filled row in `docs/runtime-verification.md`; until then it is "wired, unverified".

## 9. Definition of done

### Alarm PRs

- [ ] Every implemented **pure/persistence** case has a test whose name starts with its ID. The H rows are device-verified in the `verify/device` PR (§8.2 step 9), never claimed by a foundation PR.
- [ ] The PR description lists the case IDs and any IDs intentionally not covered.
- [ ] No policy logic lives in `BroadcastReceiver`, `Service` or `Activity`.
- [ ] This document is updated if a rule or boundary changed.
- [ ] `./gradlew lintDebug testDebugUnitTest assembleDebug` passes.

### UI PRs

- [ ] State is hoisted and the "next ring" decision lives in a pure read model fed by explicit `now`/`zone`; composables only format it.
- [ ] Every write goes through `ScheduleEditor`/`AlarmRuntime`; no click handler writes the repository directly.
- [ ] Schedule writes run in the app scope and surface a typed outcome (`Saved`, `SavedNotArmed`, `Failed`); leaving the screen cannot cancel the reconcile after the commit.
- [ ] Empty, loading and error states exist, with semantics and touch targets checked per `docs/testing.md`.
- [ ] The PR lists the new strings and the §7 case IDs the flow exercises.

## 10. Decisions and open questions

| ID | Question | Decision / proposal |
|---|---|---|
| O1 | Rule time edited while a dose is pending | **Resolved:** delete that rule's `PENDING` rows, keep terminal history, no missed notification (R8) |
| O2 | Disabled/deleted rule with an outstanding pending dose | **Resolved:** delete `PENDING` rows, keep terminal history (R8) |
| O3 | Multi-day phone-off gap | **Resolved for v1:** history shows "No doses recorded for N days"; no backfill |
| O4 | Two pills at the same time, actions | One ring group; the ring screen gives each pill its own Taken action |
| O5 | Force-stop by the user | Android cancels alarms; nothing can ring until the app runs again. Document, do not work around |
| O6 | UI state ownership (ViewModel vs plain state holder) | **Resolved:** the snapshot source owns the display read state and one joinable display read; `read/` is the one reader seam (`SnapshotReads`/`CalendarReads`), implemented directly by the repository. The home module owns route, Back policy and write-state consumption. Screens render the read state through one shared gate. The Activity restores the route across process death; the editor draft still uses `rememberSaveable` and a `Saver`, so no ViewModel dependency was needed. Dose actions run through one app-scoped action seam shared by the list and ring, with an observable single-flight busy fact and typed outcomes; ring results carry the ring session so a later ring ignores stale results, and a fresh ring clears finished state. The ring keeps only the snooze dialog, rejection/failure message and close-on-applied behaviour |
| O7 | Snooze-until target that crosses a later dose | **Resolved:** the picker allows it and warns inline; the later dose supersedes (R2) |
| O8 | Widget toolkit (Glance vs RemoteViews) | **Resolved:** RemoteViews. No new dependency or Compose runtime in the launcher; minSdk 26; the existing snapshot, action broadcast and strings are reused |
| O9 | Export format and import semantics | **Resolved:** versioned JSON of pills/rules/doses/settings; custom sounds are device-local and omitted; import replaces all local data after confirmation; no merge in v1 |
| O10 | Import atomicity across settings and SQLite | **Open follow-up:** settings still live in `SharedPreferences`. A confirmed import is non-cancellable and restores settings when the database transaction fails, but a process death between the settings write and the commit is not journaled. Preferred fix: move the five settings into SQLite (schema v4) and replace all of `BackupData` in one transaction. |

## 11. References

- Alarms and exact alarms — https://developer.android.com/develop/background-work/services/alarms
- Doze and app standby — https://developer.android.com/training/monitoring-device-state/doze-standby
- Notifications — https://developer.android.com/develop/ui/views/notifications
- Boot completed — https://developer.android.com/reference/android/content/Intent#ACTION_BOOT_COMPLETED
- Prior art / review guidance: `android-workmanager-notifications` skill from
  https://github.com/krutikJain/android-agent-skills
- Ring-duration defaults — https://alarmify.com/fr/how-to/how-long-should-alarm-ring/
  and https://www.itechguides.com/22-new-tricks-for-your-google-pixel-clock-app/
