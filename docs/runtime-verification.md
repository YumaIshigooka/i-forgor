# Runtime verification (H1–H8)

**Status: H1–H8 not run on a device yet.** This is the manual matrix for the
Android runtime foundation. A result is not a claim until it is filled in here
with the device, API level and outcome. It is the input to the `verify/device`
PR — step 9 of [`docs/alarm-policy.md` §8.2](alarm-policy.md#82-remaining).
The automated instrumented suite is recorded below; passing it does not mark
an H row.

## Devices / API levels

| API | Why |
|---|---|
| 26 | minimum supported |
| 33 | `POST_NOTIFICATIONS` runtime permission |
| 34 | full-screen-intent restrictions, exact-alarm defaults |
| 35 | `BOOT_COMPLETED` mediaPlayback FGS restriction |
| 37 | background-audio hardening |

## Matrix

| ID | Steps | Expected |
|---|---|---|
| H1 | Ring, tap Taken / Snooze / Skip from the notification | repository state matches the action; notification disappears |
| H2 | Ring, let the timeout expire | audio and vibration stop; wake lock released; auto-snooze or missed summary |
| H3 | Fire a second pill at the same time while ringing | one audio stream; the notification lists/merges both doses; the ring deadline is not reset |
| H4 | `FULL_SCREEN` pill vs `NOTIFICATION` pill, full-screen permission granted/denied | full-screen RingActivity when allowed; heads-up notification when denied |
| H5 | Miss two doses, then a third | visually grouped per-dose notifications; Taken late/Skip affects only that dose |
| H6 | Boot/permission fallback with no service | dismissible notification with actions; AlarmManager timeout auto-snoozes or marks missed |
| H7 | Force a `startForeground` rejection (e.g. direct service start from a boot receiver on API 35) | no crash; fallback notification 42 with actions and an AlarmManager timeout |
| H8 | Ring, then change the system time/timezone so the dose is no longer due | audio keeps running and notification 42 stays until end/timeout/action; it is not cancelled by the catch-up pass |

## Permission and lifecycle checks

- `POST_NOTIFICATIONS` denied → permission gate explains, then grant → actions appear.
- Exact-alarm denied → inexact fallback; grant via the gate and the
  `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` receiver re-arms.
- Boot during grace (`BOOT_COMPLETED`) → no mediaPlayback FGS; a
  system-sound ring notification is posted instead.
- Alarm-caused process start (force-stop, then an exact alarm fires) → no
  `Application.onCreate` boot catch-up racing `onAlarm`; one ring, one
  deadline. Opening the app afterwards still catches up.
- `RingService` starts playback only from `MediaPlayer.OnPreparedListener`;
  create/prepare/start/release happen on the main thread.
- A rejected `startForeground` (background restriction, missing type,
  security) posts the fallback instead of crashing, and the fallback
  notification survives the service teardown; see H7.
- A missing or unreadable pill sound, or a file that opens but fails while
  preparing asynchronously, is caught during setup or preparation and the ring
  uses the system-sound channel instead of going silent.
- Rotate or otherwise recreate `MainActivity` → boot catch-up does not run
  again.
- Time zone change and time set → alarms re-armed for the new zone.
- Device idle/Doze → exact alarm fires; inexact fallback may be late.
- Lock screen → generic public version and a redacted ring screen; pill names hidden, screenshot blocked.
- Force-stop → alarms are cancelled by Android; opening the app re-arms them.
- Direct Boot → not supported; alarms return after the first unlock.

## Instrumented harness (step 8)

`./gradlew connectedDebugAndroidTest` runs `app/src/androidTest` in the debug
app process. The helper in `instrumented/AppHarness.kt` resets through the
empty backup import, seeds the real repository, inspects active notifications
and sends notification actions through their `PendingIntent`s. The suite covers
the editor, settings and permission card through Compose semantics; the ring
screen's unlocked/locked presentation and Taken/Snooze/Skip; the notification
permission gate; ring and missed notification actions; the full-screen-intent
permission mapping; AlarmManager registration; and an `AlarmReceiver` delivery.

It is not the H matrix. System permission dialogs, the real full-screen ring
activity, audio/vibration, boot and force-start restrictions, widget/launcher
behaviour and timezone changes remain manual. The optional emulator CI job is
manual-only (`workflow_dispatch`).

## Widget checks (step 6)

| ID | Steps | Expected |
|---|---|---|
| W1 | Add the widget with no pending doses, then create a schedule; also try with an unreadable database | loading then empty/next-dose state; a failed read shows the error state rather than an empty schedule; no polling |
| W2 | Tap Taken on the widget (app process alive and after force-stop) | the runtime applies the action exactly as the notification action; the next dose or empty state replaces the row |
| W3 | API 26: schedule write, alarm firing and action from the widget | widget updates each time; survives launcher restart |
| W4 | API 34+: leave the widget on the home screen for a day, change timezone | no periodic polling (`updatePeriodMillis=0`), labels follow the new zone, battery behaviour unchanged |

## Backup checks (step 7)

The SAF picker, provider access and a real device's Settings UI are outside the
JVM suite. These rows stay unverified until recorded here.

| ID | Steps | Expected |
|---|---|---|
| BK1 | Settings → Backup & restore → Export a file, with pills, a course window, a per-weekday time, a taken dose, old history and a non-default setting; include a pill with a custom sound | "Backup saved."; the chosen file is versioned JSON with pills, rules, every dose and settings, but no custom sound; the screen reports any skipped rows; no storage permission prompt |
| BK2 | On a clean install (or after deleting data), import that file and confirm | all pills, reminders, history and settings restored; old local data gone; imported rules are armed; custom sounds are gone and restored pills use the system sound; the widget follows |
| BK3 | Import a truncated, non-JSON or newer-version file; cancel the confirmation on a valid file | the matching error or a confirmation that names the selected file; "Replace all local data?" cancellation; local data and alarms unchanged |
| BK4 | Make the file provider refuse access, or background/kill the app while the file is being read | no partial local data; the next launch is consistent and does not crash |

## Result log

| Date | Device | API | Case | Result | Notes |
|---|---|---|---|---|---|
| — | — | — | — | not run | foundation PR only |
| — | — | — | W1–W4 | not run | widget PR only |
| — | — | — | BK1–BK4 | not run | export/import PR only |
| 2026-12-18 | Pixel AVD (`sdk_gphone64_x86_64`, emulator, Android 15) | 35 | instrumented suite | 20/20 passed | step 8 harness; H1–H8 still not run |
