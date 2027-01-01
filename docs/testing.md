# Testing standard

**Status:** Accepted · applies to every PR that changes code or behaviour
**Last updated:** 2026-12-24

Applies to every PR that changes code or behaviour. Documentation- and
tooling-only PRs may use `n/a` for the contract-case checklist.

Thorough tests are how the app stays stable, not a box to tick. The goal is
confidence in the risky paths, not a coverage percentage.

## Principles

- **Test behaviour, not implementation.** A refactor should not require
  rewriting tests unless the contract changed.
- **Deterministic.** No wall clock, no default timezone, no sleeps, no network.
- **One reason to fail.** A failing test should point at a specific rule.
- **Names state the behaviour.** Contract cases use their IDs (`A3`, `P1`).
- **A test must be able to fail.** Assertions should catch the regression you
  care about, not just exercise code.

## Required coverage per change

| Change | Minimum tests |
|---|---|
| Pure domain logic | happy path, boundary ±1, empty/null/invalid input, timezone/DST |
| Persistence | round-trip, reopen, constraints, duplicate/conflict, transaction rollback, migration/fresh-schema equivalence **when the schema version changes** |
| State machine | every legal transition, illegal transitions, terminal states, idempotency |
| User-provided text | hostile corpus: quotes, `;`, `--`, `%`, `_`, newline, Unicode/emoji, very long, empty, whitespace-only |
| Time-based logic | fixed `now`/`ZoneId`, midnight, month/year boundary, leap day, DST gap/overlap |
| Android-only behaviour | instrumentation or manual; do not claim unit-test coverage |
| UI | semantics/accessibility; screenshots only where they add signal |

## Test tiers

| Tier | Tool | Scope |
|---|---|---|
| Unit | JUnit 4 | domain, policy, state machines |
| Persistence | Robolectric | SQLite, SharedPreferences |
| Instrumented | AndroidX Test | alarms, notifications, permissions, reboot |
| Manual / OEM | — | device battery managers, autostart, audio routing |

## Instrumented suite

`app/src/androidTest` drives the real `IForgorApp` container and Android
services with AndroidX Test. `connectedDebugAndroidTest` runs it; the optional
CI job is manual (`workflow_dispatch`).

The shared harness (`instrumented/AppHarness.kt`) resets the app through the
empty backup import, seeds pills/rules/doses through the repository, awaits
asynchronous side effects, inspects active notifications and sends notification
actions through their real `PendingIntent`s. Android Test Orchestrator runs each
case with `clearPackageData`, so a failed case cannot leave controllers,
queued app-scoped work or notifications behind for the next one. The suite
covers:

- Compose semantics for the pill editor, settings and permission card;
- the calendar: selected-day history, non-today confirmation, a successful
  past-day action with month refresh, flinging and slow-dragging between months, and an aged missed-notification action
  reaching the repository generation;
- the ring screen, including the locked presentation and Taken/Snooze/Skip;
- notification permission, ring/missed notification actions and per-dose
  grouping;
- the full-screen-intent permission gate;
- AlarmManager registration (via `dumpsys alarm`) and an `AlarmReceiver`
  delivery.

The calendar state machine and source/runtime generation rules also have unit
coverage in `CalendarSessionTest`, repository retention tests and
`AlarmRuntimeTest`, and the month pager's page mapping in `CalendarPagesTest`.
The current instrumented suite has 38 cases. The manual API 35 run is currently
blocked on the standard GitHub-hosted runner. A local API 37 run on 2026-12-31
passed 33/35; the two snooze cases also fail on `main`. With the harness fix in
#70 merged in, a local API 37 run on 2027-01-01 passed 38/38. The
[runtime-verification case ledger](runtime-verification.md#case-ledger)
records both. Earlier 20-case passes on API 26–37 predate the calendar tests.

The `POST_NOTIFICATIONS` grant rule is a no-op below API 33. Keep instrumented
test method names space-free (camelCase): Kotlin backtick names can leak into
generated local-class names that D8 rejects below DEX version 040.

This is not the H1–H8 matrix: system permission dialogs, the full-screen ring
activity, audio/vibration, boot/force-start restrictions and timezone changes
remain manual device work. Calendar date-picker/Today/month-arrow navigation,
pager feel and RTL paging, future read-only presentation, loading/failure/retry,
TalkBack and rotation remain manual checks tracked under
[calendar checks](runtime-verification.md#calendar-checks).

## Determinism rules

- Pass `now` and `ZoneId` explicitly; never read `Instant.now()` or the default
  zone inside logic under test.
- Use fixed locales for formatted output.
- No `Thread.sleep`; use virtual time (`kotlinx-coroutines-test`) or injected
  clocks.
- No test-order dependencies and no shared mutable fixtures.
- No network or real device state.

## Anti-patterns

- Only testing the happy path.
- Asserting that a call "did not throw" and nothing else.
- Mocking your own domain classes instead of using real values.
- Testing framework/library behaviour rather than our contract.
- Chasing line coverage while leaving boundaries untested.
- Flaky time or ordering assumptions.

## Edge-case checklist

Use this when writing tests for a new function:

- [ ] empty / null / blank input
- [ ] zero, negative, `Int.MAX_VALUE`
- [ ] duplicate/conflict
- [ ] boundary exactly at, and ±1 around, every threshold
- [ ] Unicode and punctuation in user text
- [ ] very long strings
- [ ] reopen / process death / new instance
- [ ] migration from the previous schema (only when a new schema version exists)
- [ ] concurrent or repeated invocation (idempotency)
- [ ] DST gap, DST overlap, midnight, leap day
- [ ] disabled/deleted parent rows

## PR checklist

- [ ] Contract case IDs are listed in the description, or `n/a` for docs/tooling PRs.
- [ ] Each new or changed public function has at least one failure/boundary test.
- [ ] Unit and persistence tests pass in CI; device checks are run separately.
- [ ] When UI, permission, notification or alarm-runtime code changes, run
      `./gradlew connectedDebugAndroidTest` on an emulator or record the gap.
- [ ] Device-only behaviour is labelled as such, not claimed as unit coverage.
- [ ] `./gradlew spotlessCheck lintDebug testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease` passes.

## References

- Testing fundamentals — https://developer.android.com/training/testing/fundamentals
- Local unit tests — https://developer.android.com/training/testing/local-tests
- Robolectric — https://robolectric.org/
- JUnit 4 — https://junit.org/junit4/
- Alarm/snooze contract and case IDs — [alarm-policy.md](alarm-policy.md)
- Schema, migration and backup policy — [persistence.md](persistence.md)
