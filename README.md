# I Forgor

A small, offline, no-ads pill reminder for Android.

## Status

**Pre-alpha.** The foundation and the Android alarm runtime are on `main`
(through PR #28) and covered by unit and Robolectric tests:

- domain model and a DST-safe schedule engine,
- SQLite persistence with a rule/dose state machine and corrupt-row tolerance,
- pure alarm/snooze/missed decisions (`AlarmPolicy`), with the contract and
  test matrix in [`docs/alarm-policy.md`](docs/alarm-policy.md),
- `AlarmManager`/boot/ring/notification wiring with one owner per ring, a
  write-then-reconcile schedule seam and one batched dose plan per policy pass,
- the full-screen ring screen and the permission gate.

The app still has **no way to create a schedule**: it opens to the permission
gate and can only ring a dose that already exists in the database. The pill
list/editor, snooze-until picker, settings screen, history, widget and
export/import are the remaining roadmap; the ordered PR sequence is
[§8 of the alarm contract](docs/alarm-policy.md#8-pr-plan). The H1–H8 runtime
matrix is **wired but not device-verified**; see
[`docs/runtime-verification.md`](docs/runtime-verification.md).

## Principles

- **Offline by default.** No `INTERNET` permission, no analytics, no network SDKs.
- **Your data stays on the phone.** Cloud backup and device-to-device transfer
  are opted out; export/import is a planned explicit feature.
- **No ads.**
- **No background polling.** Alarms are exact when the user grants exact-alarm
  access; otherwise the scheduler falls back to an inexact alarm. Nothing polls
  when the device is idle.
- **Small dependency surface.** Hand-written SQLite instead of Room; see
  [`docs/persistence.md`](docs/persistence.md) for the trade-off.

## Build

Requirements:

- JDK 25
- Android SDK 37.1 / build-tools 37.0.0

```bash
./gradlew spotlessCheck lintDebug testDebugUnitTest assembleDebug
./gradlew assembleRelease   # unsigned; signing is not configured yet
```

The release APK is written to `app/build/outputs/apk/release/`. CI also builds
it and uploads the unsigned artifact.

## Architecture

| Layer | Responsibility |
|---|---|
| `domain/` | pure models, schedule math, alarm policy; no Android, no clock |
| `data/` | SQLite schema and repository; transactions, state machine, snapshot |
| `alarm/` | AlarmManager, boot receiver, ring service, notifications, runtime |
| `ui/` | Compose theme, permission gate and the full-screen ring screen |
| `docs/` | alarm contract and roadmap, persistence decisions, testing standard, device matrix |

## Documentation

- [Alarm and snooze policy](docs/alarm-policy.md) — R1–R10, state machine, A–H
  cases, and the [remaining PR roadmap](docs/alarm-policy.md#8-pr-plan).
- [Persistence](docs/persistence.md) — schema, migrations, backups, retention debt.
- [Testing standard](docs/testing.md) — what a PR is expected to cover.
- [Runtime verification](docs/runtime-verification.md) — the H1–H8 device matrix.

## Known limitations

- There is no schedule UI yet: pills and rules can only be created through the
  repository API, so a fresh install cannot remind anyone.
- H1–H8 have not been run on a device yet.
- If exact-alarm access is denied, alarms can be inexact and late; the app
  falls back to a system-sound ring notification when the alarm eventually fires.
- `POST_NOTIFICATIONS`, exact-alarm and full-screen requests are in the
  permission gate; without them a ring can be silent, invisible or not
  full-screen.
- Direct Boot is not supported: alarms are restored after the first unlock.
- The pill list/editor, snooze-until picker, per-pill ring style/sound picker,
  settings screen, history, widget and export/import are not built yet.
- Dose history is unbounded and the snapshot is still read in full; retention
  and targeted refresh are planned with the history screen
  ([persistence](docs/persistence.md)).

## License

No license has been chosen yet. The repository is private and pre-alpha; a
license will be added before any distribution.
