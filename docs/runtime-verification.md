# Runtime verification (H1–H8)

**Status: first emulator pass recorded; H1–H8 are not complete.** The pass is
recorded below. H1, H2, H3, H5, H6 and H8 have results; H4 failed on API 33/34,
H8 also produced a duplicate-dose finding, and H7 was not forced. The
permission/lifecycle checklist and physical-device/OEM runs remain open. A
result is a claim only for the device, API and conditions in the affected row.
This is the input to the `verify/device` PR — step 9 of
[`docs/alarm-policy.md` §8.2](alarm-policy.md#82-remaining). The automated
instrumented suite is recorded below; passing it does not by itself mark an H
row.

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

## Step 9 emulator pass (partial)

Date: 2026-12-18/19. The AVDs used Google APIs x86_64 images. The debug APK and
test APK were installed, `POST_NOTIFICATIONS` was granted with `pm grant` on
API 33+, and `SCHEDULE_EXACT_ALARM` or `USE_FULL_SCREEN_INTENT` was set with
`appops` only where the case needed it. These are emulator results and do not
replace physical-device/OEM runs.

### Instrumented suite

| API | AVD | Cases |
|---|---|---|
| 26 | `iforgor-26` (`sdk_gphone_x86_64`, Android 8.0) | 15/15; the five `POST_NOTIFICATIONS`-gated cases are filtered by `@SdkSuppress` |
| 33 | `iforgor-33` (Google APIs, Android 13) | 20/20 |
| 34 | `iforgor-34` (Google APIs, Android 14) | 20/20 |
| 35 | `iforgor-35` (Google APIs, Android 15) | 20/20 |
| 37 | `iforgor-37` (Google APIs, API 37) | 20/20 committed cases; the 27/27 run also included seven temporary verification fixtures |

The API 26 run first failed the editor validation assertion because the
supporting error text was off-screen after the test scrolled to Save. That was
a test defect, fixed in #41 by scrolling to the error before asserting it, and
the 15 applicable cases then passed.

### H1–H8

| ID | API / device | Result | Evidence |
|---|---|---|---|
| H1 | 33 / `iforgor-33` | pass | The service notification 42 listed Taken, Snooze 10 min and Skip. Tapping each from the notification shade cleared the notification and service and changed the repository row: Taken, snoozed PENDING (with a new target), and Skipped. |
| H2 | 33 / `iforgor-33` | pass | A ring started at 23:28 and auto-snoozed at 23:43 (the default 15-minute timeout). The wake lock was acquired and released, notification 42 and the service ended, no MediaPlayer remained, and the dose was PENDING with `autoSnoozeCount = 1` and a new `snoozedUntil`. Audible/vibration output was not directly observable on the headless emulator. |
| H3 | 33 / `iforgor-33` | pass | Two rules fired at the same minute. The notification read “H3 first, H3 second”; there was one `RingService` record, one MediaPlayer/audio-playback client and one wake lock. Deadline preservation is covered by `RingSessionTest`; the emulator run did not wait for a second deadline. |
| H4 | 33, 34 / `iforgor-33`, `iforgor-34` | **fail — finding** | With full-screen allowed (API 34 app-op allow; API 33 pre-restriction) and the final notification carrying a non-null `fullscreenIntent`, `RingActivity` did not start on API 33 (screen off) or API 34 (screen off and PIN-locked; screen on and PIN-locked). Permission denied correctly produced `fullscreenIntent = null`. `PermissionInstrumentationTest` passes because it checks the notification payload, not the OS launch. |
| H5 | 33, 34, 35, 37 / instrumented suite | pass | `NotificationInstrumentationTest` posted two per-dose missed notifications (group `missed`, distinct ids), sent Taken late to one, and verified only that dose changed while its notification cleared and the other remained. The rendered SystemUI grouping was not visually inspected. |
| H6 | 35 / `iforgor-35` | pass | After boot, `BootReceiver` posted notification 42 on channel `ring_fallback` with `AUTO_CANCEL` and three actions; no `RingService` was running and a `RING_TIMEOUT` alarm was scheduled. The app had to be unstopped and notification-permitted first; the timeout handler itself is covered by H2. |
| H7 | — | not forced | `FOREGROUND_SERVICE_MEDIA_PLAYBACK` is a non-revocable normal permission, and the production `BootReceiver` deliberately avoids a service start on `BOOT_COMPLETED` on API 35. The handler is covered by the JVM `RingServiceTest`; the real platform rejection was not produced. |
| H8 | 33 / `iforgor-33` | pass with finding | Changing Europe/Madrid to America/New_York while ringing left notification 42, the service and the MediaPlayer running. The catch-up pass also materialized an additional dose for the new local date (rule 8: local 2026-12-19 00:00 CET and 2026-12-18 00:00 EST); the next ring action marked both TAKEN. The ring was not cancelled, but the duplicate dose is finding F2. |

### Checklist coverage

Covered by this pass: boot fallback with no service (H6), the granted
`POST_NOTIFICATIONS` path, alarm-caused ring starts (H1–H3), and a timezone
change while ringing (H8). Not run: denied notification permission and exact
alarm permission flows, a force-stop/alarm-caused process start race, Doze,
rotation, the force-stop re-arm check, the redacted lock-screen/public version,
corrupt-sound fallback on a device, and physical-device/OEM checks.

### Findings

- **F1 — H4 full-screen ring does not launch (API 33/34 emulators).** The final
  ring notification carries the `fullscreenIntent`, `canUseFullScreenIntent()`
  is true, and on API 34 the platform permission and app-op are granted (API 33
  has no such permission gate); the system still does not start `RingActivity`
  from a scheduled rule alarm. This needs a focused follow-up (and reproduction
  on a physical device) before H4 can close. The foreground notification is
  posted first and then updated with the full-screen intent, which is a likely
  area to inspect.
- **F2 — timezone catch-up materializes a second dose.** Changing timezone
  across a local-date boundary while a ring is active leaves the ring running
  (correct) but also creates another row for the same rule on the new local
  date; a subsequent action applies to both. This is a data-level follow-up,
  not a reason to cancel the active ring.
- **Unverified — H7.** See the table; the platform rejection could not be
  produced without changing the production path.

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
| 2026-12-18 | Pixel AVD (`sdk_gphone64_x86_64`, emulator, Android 15) | 35 | instrumented suite | 20/20 passed | step 8 baseline |
| 2026-12-18 | AVD `iforgor-26` (`sdk_gphone_x86_64`, Android 8.0) | 26 | instrumented suite | 15/15 passed | five `POST_NOTIFICATIONS`-gated cases filtered |
| 2026-12-18 | AVD `iforgor-33` (Google APIs, Android 13) | 33 | instrumented suite | 20/20 passed | |
| 2026-12-18 | AVD `iforgor-34` (Google APIs, Android 14) | 34 | instrumented suite | 20/20 passed | |
| 2026-12-18 | AVD `iforgor-35` (Google APIs, Android 15) | 35 | instrumented suite | 20/20 passed | |
| 2026-12-18 | AVD `iforgor-37` (Google APIs, API 37) | 37 | instrumented suite | 20/20 committed cases | 27/27 including seven temporary setup fixtures |
| 2026-12-18/19 | AVD `iforgor-33` | 33 | H1 | pass | Taken, Snooze and Skip tapped from notification 42 |
| 2026-12-18/19 | AVD `iforgor-33` | 33 | H2 | pass | default 15-minute ring timeout; wake lock released; auto-snoozed |
| 2026-12-18/19 | AVD `iforgor-33` | 33 | H3 | pass | two simultaneous rings merged; one service, one MediaPlayer |
| 2026-12-18/19 | AVD `iforgor-33`, `iforgor-34` | 33, 34 | H4 | fail — finding | `fullscreenIntent` present when allowed, but `RingActivity` did not start |
| 2026-12-18 | AVD `iforgor-33`, `iforgor-34`, `iforgor-35`, `iforgor-37` | 33, 34, 35, 37 | H5 | pass | missed notifications grouped per dose; Taken late affected one |
| 2026-12-18/19 | AVD `iforgor-35` | 35 | H6 | pass | boot fallback notification 42, no service, timeout alarm scheduled |
| 2026-12-18/19 | — | — | H7 | not forced | platform rejection not produced; JVM handler test only |
| 2026-12-18/19 | AVD `iforgor-33` | 33 | H8 | pass with finding | ring persisted; catch-up created a duplicate dose for the new local date |
