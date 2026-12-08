# Testing standard

**Status:** Accepted · applies to every PR that changes code or behaviour
**Last updated:** 2026-12-08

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
- [ ] Device-only behaviour is labelled as such, not claimed as unit coverage.
- [ ] `./gradlew spotlessCheck lintDebug testDebugUnitTest assembleDebug assembleRelease` passes.

## References

- Testing fundamentals — https://developer.android.com/training/testing/fundamentals
- Local unit tests — https://developer.android.com/training/testing/local-tests
- Robolectric — https://robolectric.org/
- JUnit 4 — https://junit.org/junit4/
- Alarm/snooze contract and case IDs — [alarm-policy.md](alarm-policy.md)
- Schema, migration and backup policy — [persistence.md](persistence.md)
