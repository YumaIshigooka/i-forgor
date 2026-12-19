# Contributing

This is a solo pre-alpha project, but the process is intentionally explicit.

## Before a PR

- Read the contract you are changing: [`docs/alarm-policy.md`](docs/alarm-policy.md)
  for alarm behaviour, [`docs/persistence.md`](docs/persistence.md) for storage.
- Follow [`docs/testing.md`](docs/testing.md). A test must be able to fail.
- Keep PRs small and scoped. Stack them when a later change depends on an
  earlier one.

## PR description

Include:

- **What** and **why**.
- The contract case IDs implemented or changed (`A3`, `P23`, …), or `n/a`.
- References/commands used.
- How you verified it.
- Review pointers and any honest gaps.

## Commands

```bash
./gradlew spotlessCheck lintDebug testDebugUnitTest assembleDebug assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest   # requires an emulator or device
./gradlew assembleRelease
```

The connected command needs an emulator or device; run it when UI, permission,
notification or alarm-runtime code changes, or record the gap. The normal CI
gate still compiles the instrumented APK. A PR is not ready while the
format/lint/unit/build commands fail, or while CI is red.

## Behaviour changes

If a change alters alarm, snooze, missed-dose, boot or notification behaviour,
update `docs/alarm-policy.md` in the same PR and add the matching test.
