# I Forgor

A small, offline, no-ads pill reminder for Android.

## Status

**Pre-alpha.** The foundation, the Android alarm runtime and the first UI are
on `main`, covered by unit and Robolectric tests:

- domain model and a DST-safe schedule engine,
- SQLite persistence with a rule/dose state machine and corrupt-row tolerance,
- pure alarm/snooze/missed decisions (`AlarmPolicy`), with the contract and
  test matrix in [`docs/alarm-policy.md`](docs/alarm-policy.md),
- `AlarmManager`/boot/ring/notification wiring with one owner per ring, a
  write-then-reconcile schedule seam and one batched dose plan per policy pass,
- the full-screen ring screen and a non-blocking permission card,
- a daily agenda and editor: today's occurrences in chronological order (one
  row per reminder time), per-occurrence Take/Taken with taken rows outlined,
  a separate "Pills not due today" section, and today's missed/snoozed/skipped
  states; the editor holds name, strength, notes, units, active, one or more
  daily times with per-weekday custom times and an optional course window, plus
  per-pill ring style and sound; delete with confirmation at the bottom of the
  editor, optionally removing the pill's dose history. Saves go through
  `ScheduleEditor`, so alarms are re-armed or cancelled immediately (R8),
- a full month calendar above the agenda: choosing a day shows that day's
  doses, with today's current-pill agenda, kept deleted-pill history on past
  days, read-only future occurrences, on-demand history outside the snapshot,
  and confirmation before editing a non-today dose,
- snooze-until on the ring screen, warning when a later dose will supersede the
  chosen target (R4/R2),
- a settings screen for the grace period, ring duration, snooze defaults and the
  automatic-snooze limit; saving reconciles the alarms once,
- a bounded snapshot: the last 30 days of terminal doses plus every pending or
  snoozed dose; older history stays in the database and the calendar loads it
  on demand,
- a home-screen widget: the next two unresolved/upcoming doses, with a Taken
  button and a once-daily local-midnight refresh; no polling,
- explicit export/import: versioned JSON of every pill, reminder, dose and
  setting through the system file picker; import validates the file, asks for
  confirmation, then replaces the database in one transaction and re-arms alarms.
  Custom ring sounds stay on the phone and are not part of a backup,
- an Android instrumented suite for the editor, ring screen, settings,
  permission gate, notification actions and alarm registration/delivery, run
  through the real app container; the API/device results are in the
  [case ledger](docs/runtime-verification.md#case-ledger).

The remaining roadmap is [§8 of the alarm contract](docs/alarm-policy.md#8-pr-plan).
The H1–H8 runtime matrix has a first, partial emulator pass. The
[case ledger](docs/runtime-verification.md#case-ledger) is the canonical record;
the matrix is not complete, and the permission/lifecycle checklist and
physical-device runs remain open. The backup SAF checks (BK1–BK4) are still not
device-verified.

## Principles

- **Offline by default.** No `INTERNET` permission, no analytics, no network SDKs.
- **Your data stays on the phone.** Cloud backup and device-to-device transfer
  are opted out; the only way data leaves the device is an explicit export the
  user saves through the system file picker.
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
- an emulator or device for the instrumented suite

```bash
./gradlew spotlessCheck lintDebug testDebugUnitTest assembleDebug assembleDebugAndroidTest
./gradlew connectedDebugAndroidTest   # requires an emulator or device
./gradlew assembleRelease   # signed when release signing variables are set
```

The release APK is written to `app/build/outputs/apk/release/`. CI also builds
it and uploads the unsigned artifact. Pushing a `vX.Y.Z` tag runs the
[Release workflow](.github/workflows/release.yml), which signs the APK and
creates a draft GitHub release. See [Releasing](docs/releasing.md) for the
signing environment and tag rules.

## Architecture

| Layer | Responsibility |
|---|---|
| `domain/` | pure models, schedule math, alarm policy; no Android, no clock |
| `time/` | one wall-clock/zone seam (`AppTime`); the container injects the same instance everywhere and tests provide fixed or mutable providers |
| `read/` | the one reader seam: `SnapshotReads`/`CalendarReads` plus the snapshot, read-state and day-range models; implemented directly by the repository |
| `data/` | SQLite schema and repository; transactions, state machine, snapshot, versioned backup JSON |
| `home/` | application `PillHome`: route, Back policy and write-state ownership |
| `backup/` | SAF document I/O and the app-scoped export/import confirmation flow |
| `alarm/` | AlarmManager, boot receiver, ring service, notifications, runtime |
| `ui/` | Compose theme, permission card, pill/editor/settings/backup/ring screens and the home-screen widget; screens render the read seam and app-scoped controllers and import no data types or container |
| `docs/` | alarm contract and roadmap, persistence decisions, testing standard, device matrix |

## Documentation

- [Alarm and snooze policy](docs/alarm-policy.md) — R1–R10, state machine, A–H
  cases, and the [remaining PR roadmap](docs/alarm-policy.md#8-pr-plan).
- [Persistence](docs/persistence.md) — schema, migrations, backups, retention debt.
- [Calendar plan](docs/calendar-plan.md) — the implemented replacement for the
  removed History screen.
- [Testing standard](docs/testing.md) — what a PR is expected to cover.
- [Releasing](docs/releasing.md) — signing, versioning and the draft release
  flow.
- [Runtime verification](docs/runtime-verification.md) — the H1–H8 device matrix
  plus calendar, widget and backup checks.

## Known limitations

- H1–H8 have not been run on a physical device yet. The first emulator pass is
  partial; its outcomes and open findings are in the
  [case ledger](docs/runtime-verification.md#case-ledger).
- If exact-alarm access is denied, alarms can be inexact and late; the app
  falls back to a system-sound ring notification when the alarm eventually fires.
- `POST_NOTIFICATIONS`, exact-alarm and full-screen requests are in the
  permission card; without them a ring can be silent, invisible or not
  full-screen.
- Direct Boot is not supported: alarms are restored after the first unlock.
- Import replaces all local data; it never merges with what is already there.
  Backups include every readable, restorable row, including terminal history
  older than the 30-day snapshot, and are capped at 16 MiB. Unreadable or
  unrepresentable rows are skipped on export and the screen reports the count.
  Custom ring sounds are not backed up; restored pills use the system alarm sound.
- Terminal doses older than 30 days are not in the snapshot; the calendar loads
  them on demand and exported backups include them.

## License

No license has been chosen yet. The repository is private and pre-alpha; a
license will be added before any distribution.
