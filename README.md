# I Forgor

A small, offline, no-ads pill reminder for Android.

## Status

**Pre-alpha.** The foundation is implemented and tested:

- domain model and a DST-safe schedule engine,
- SQLite persistence with a rule/dose state machine,
- pure alarm/snooze/missed decisions (`AlarmPolicy`),
- a contract and test matrix in [`docs/alarm-policy.md`](docs/alarm-policy.md).

AlarmManager/boot/ring/notification wiring exists and the app opens to a
permission gate. The UI, settings screen and widget are next. Runtime H1–H5 are
**wired but not device-verified**; see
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
| `ui/` | Compose theme and the permission gate; product screens are not wired yet |
| `docs/` | the alarm contract, persistence decisions and testing standard |

## Documentation

- [Alarm and snooze policy](docs/alarm-policy.md) — R1–R10, state machine, A–H cases.
- [Persistence](docs/persistence.md) — schema, migrations, backups, retention debt.
- [Testing standard](docs/testing.md) — what a PR is expected to cover.
- [Runtime verification](docs/runtime-verification.md) — the H1–H5 device matrix.

## Known limitations

- H1–H5 have not been run on a device yet.
- If exact-alarm access is denied, alarms can be inexact and late; the app
  falls back to a system-sound ring notification when the alarm eventually fires.
- `POST_NOTIFICATIONS`, exact-alarm and full-screen requests are in the
  permission gate, but the app is not usable as a reminder until they are granted.
- Direct Boot is not supported: alarms are restored after the first unlock.
- The ring screen, snooze-until picker, widget and export are not built yet.

## License

No license has been chosen yet. The repository is private and pre-alpha; a
license will be added before any distribution.
