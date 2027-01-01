# Runtime verification (H1–H8)

**Status: first emulator pass recorded; H1–H8 are not complete.** The
[case ledger](#case-ledger) is the single source for recorded outcomes; the
matrix below defines the expected clauses. A result is a claim only for the
device, API and conditions in the ledger, and a row closes only when every
expected clause is observed. The permission/lifecycle checklist and
physical-device/OEM runs remain open. This document records step 9 of
[`docs/alarm-policy.md` §8.2](alarm-policy.md#82-remaining). The automated
instrumented suite is supporting evidence; passing it does not by itself mark
an H row.

**MVP scope (2026-12-20):** Android 15 / API 35 only. Verification on the
other API levels is deferred until after the MVP.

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
app process under Android Test Orchestrator with `clearPackageData`, so each
case starts in a fresh process and a failed case cannot leak app-scoped work
into the next one. The helper in `instrumented/AppHarness.kt` resets through the
empty backup import, seeds the real repository, inspects active notifications
and sends notification actions through their `PendingIntent`s. The suite covers
the editor, settings and permission card through Compose semantics; the ring
screen's unlocked/locked presentation and Taken/Snooze/Skip; the notification
permission gate; ring and missed notification actions; the full-screen-intent
permission mapping; AlarmManager registration; and an `AlarmReceiver` delivery.
The calendar cases cover selected-day history, non-today confirmation, a
successful past-day action with month refresh, and an aged missed-notification
action reaching the source generation.

It is not the H matrix. System permission dialogs, the real full-screen ring
activity, audio/vibration, boot and force-start restrictions, widget/launcher
behaviour, timezone changes and the calendar checks below remain manual. The
optional emulator CI job is manual-only (`workflow_dispatch`); the standard
hosted runner cannot currently boot the API 35 AVD because it has no KVM and
about 6 GB free against a required ~7.4 GB userdata allocation.

## Step 9 emulator pass (partial)

Run source: app code at #41 head `66f74d8` for the H runs and the API 33/34/37
suite runs. The API 26 and API 35 suite reruns used #41 head `01cda2f`, after
the review's capability-gated permission rule and Test Orchestrator changes.
The app code is unchanged between those revisions. The AVDs used Google APIs
x86_64 images. `POST_NOTIFICATIONS` was granted with `pm grant` on API 33+;
`SCHEDULE_EXACT_ALARM` or `USE_FULL_SCREEN_INTENT` was set with `appops` only
where a case needed it. These are emulator results and do not replace
physical-device/OEM runs.

The per-case results are in the [case ledger](#case-ledger). A suite pass is
supporting evidence only; H rows keep their own result and limits.

### Findings

- **F1 — H4 full-screen ring could fail to launch (API 33/34/35 emulators).**
  The ring notification carried the `fullscreenIntent`, `canUseFullScreenIntent()`
  was true, and keyguard was showing, but the system did not start
  `RingActivity`. #45 changed it to the first foreground notification, which
  was necessary but not sufficient: for the custom alarm sound the ring
  notification was also marked silent. On API 35 the system logged
  `FSI suppressed: suppressive group alert behavior`. The ring channel already
  disables its own sound and vibration while the service plays the chosen
  alarm, so removing the notification-level silent flag restores the alert and
  the full-screen launch. Verified on API 35 (screen off, keyguard showing): the
  13:05 alarm woke the screen and started `RingActivity`. Still to re-verify on
  API 33/34 and for the permission-denied and `NOTIFICATION` ring-style variants.
- **F2 — timezone catch-up materializes a second dose.** Changing timezone
  across a local-date boundary while a ring is active leaves the ring running
  (correct) but also creates another row for the same rule on the new local
  date; a subsequent action applies to both. This is a medication-data defect.
  Tracked in #43.
- **Unverified — H7.** The platform rejection could not be produced without
  changing the production path; the handler has JVM coverage only.

### Checklist coverage

Covered by this pass: boot fallback with no service (H6), the granted
`POST_NOTIFICATIONS` path, alarm-caused ring starts (H1–H3), and a timezone
change while ringing (H8). Not run: denied notification permission and exact
alarm permission flows, a force-stop/alarm-caused process start race, Doze,
rotation, the force-stop re-arm check, the redacted lock-screen/public version,
corrupt-sound fallback on a device, and physical-device/OEM checks.

## Widget checks (step 6)

| ID | Steps | Expected |
|---|---|---|
| W1 | Add the widget with no pending doses, then create a schedule; also try with an unreadable database | loading then next-upcoming state; a failed read shows the error state rather than an empty schedule; no polling |
| W2 | Tap Taken on the widget (app process alive and after force-stop) | the runtime applies the action exactly as the notification action; the next dose or empty state replaces the row |
| W3 | API 26: schedule write, alarm firing and action from the widget | widget updates each time; survives launcher restart |
| W4 | API 34+: leave the widget on the home screen for a day, change timezone | no periodic polling (`updatePeriodMillis=0`); one inexact local-midnight refresh; labels follow the new zone; the Today-missed set rolls over at midnight |

### Android 15 widget pass (2026-12-20)

Run on a Pixel AVD (`pixel`, `sdk_gphone64_x86_64`, Android 15 / API 35),
using the debug-signed release APK built from `d3c38e6`. This is the MVP
target surface; APIs 26/33/34/37 are deferred.

| ID | Result | Evidence | Limits |
|---|---|---|---|
| W1 | partial | widget showed "No doses scheduled" before a schedule existed and then `Aspirin — Dec 20, 2026 12:00 PM`; later added a second row; provider metadata is `updatePeriodMillis=0` | loading and unreadable-database states were not captured |
| W2 | partial | with the app alive, Taken on a projected row marked the dose and advanced the widget; with the process killed by `am kill`, Taken cold-started the process and advanced `Dec 22` to `Dec 23` | force-stop removed the widget from Pixel Launcher until the app was opened; a tap while force-stopped could not be performed |
| W3 | pass | schedule writes updated the widget; the 11:45 alarm posted ring notification 42; Taken on its widget row cleared the ring notification and advanced the rows; a launcher force-stop/restart kept the widget | W3's API 26 target is deferred; this was the API 35 equivalent |
| W4 | partial | changing the zone to `Pacific/Pago_Pago` at local 23:46 refreshed the widget, its labels and the "today" missed set; the midnight refresh fired at 00:04:39 and the missed row cleared at 00:04:46 | the local-midnight refresh is inexact and was delivered late; the missed row was the F3 catch-up row; this was a timezone/midnight simulation, not a full day unattended |

**Findings**

- **F3 — Boot catch-up can backfill before the rule existed.** Aspirin was
  created on Dec 20 at 11:31 for 12:00, with Dec 20 and Dec 21 taken early.
  Reopening the app after force-stop at 11:34 on Dec 20 created a `MISSED` row
  for Dec 19. The rule had not been created on Dec 19. Boot catch-up
  must not use a date before the pill/rule creation time, especially now that a
  future terminal row no longer blocks it.
  **Resolved for new rules by #51 (2026-12-20):** a new rule with no explicit
  course start now stores its first upcoming occurrence as its start. Verified
  by creating Wake Test at 12:56 for 13:05 and reopening after force-stop: no
  Dec 19 row. Existing rules that predate the fix retain a null start date, and
  their already-stored false history is not deleted automatically.
- **W2 force-stop limit:** On this API 35 launcher, a force-stopped app's widget
  disappeared until the app was opened again. The widget-action path was
  verified with the process killed by `am kill` instead.
- **W4 refresh latency:** The day-refresh alarm is scheduled for the next local
  midnight but is inexact; the pass observed a 4m39s delivery delay. If the
  missed set must roll over at exactly midnight, use exact alarms when the
  permission is available.


## Calendar checks

The calendar is not part of the H matrix. Unit tests in CI cover session
navigation/rollover/invalidation and repository/runtime generation. The API 35
instrumented run is blocked by the standard hosted runner; the Compose/receiver
calendar tests passed on a local API 37 AVD on 2026-12-31 (see the
[case ledger](#case-ledger)). The manual checks below remain open.

| ID | Check | Automated coverage | Manual status |
|---|---|---|---|
| C1 | Month arrows, month pager (follows the finger, settles on the nearest month, fling, RTL mirrored, vertical list scroll and day taps unaffected), month-title date picker, Today, adjacent-month selection, fixed six-week grid | session navigation/selection/`showMonth` and page-mapping tests (CI); Compose selection/month-refresh, fling and slow-drag tests (passed, API 37) | open |
| C2 | Future days read-only; past materialized history; deleted-pill archived labels; a month older than the 30-day snapshot | day read-model and range-read tests (CI) | open |
| C3 | Non-today action dialog names the date and effect; cancel writes nothing; confirm updates the row and month | selected-day cancel and confirm/month-refresh Compose tests (passed, API 37) | Skip/Snooze and full dialog copy open |
| C4 | An aged MISSED row outside the snapshot is refreshed by a notification action | repository/runtime generation tests (CI) and aged notification instrumentation (passed, API 37) | manual observation open |
| C5 | Month failure/retry; a loading month shows its dates-only grid under a progress bar without flashing; loading and failure keep the fixed body height | fixed-height state review only | open |
| C6 | TalkBack reads date/today/selected/status, and only the date (no "no doses") for a month that is not loaded; the progress bar is announced as loading; rotation and process death preserve the selection | selected-prefix accessibility assertion in Compose tests (passed, API 37) | open |

## Backup checks (step 7)

The SAF picker, provider access and a real device's Settings UI are outside the
JVM suite. These rows stay unverified until recorded here.

| ID | Steps | Expected |
|---|---|---|
| BK1 | Settings → Backup & restore → Export a file, with pills, a course window, a per-weekday time, a taken dose, old history and a non-default setting; include a pill with a custom sound | "Backup saved."; the chosen file is versioned JSON with pills, rules, every dose and settings, but no custom sound; the screen reports any skipped rows; no storage permission prompt |
| BK2 | On a clean install (or after deleting data), import that file and confirm | all pills, reminders, history and settings restored; old local data gone; imported rules are armed; custom sounds are gone and restored pills use the system sound; the widget follows |
| BK3 | Import a truncated, non-JSON or newer-version file; cancel the confirmation on a valid file | the matching error or a confirmation that names the selected file; "Replace all local data?" cancellation; local data and alarms unchanged |
| BK4 | Make the file provider refuse access, or background/kill the app while the file is being read | no partial local data; the next launch is consistent and does not crash |

## Case ledger

| Date | Case | Device / API | Result | Evidence | Limits / follow-up |
|---|---|---|---|---|---|
| 2027-01-01 | Instrumented suite | AVD `Pixel_10a` / 37 | pass | 38/38 on the calendar-pager branch merged with the seeding fix in #70, each case run alone after `pm clear`; includes the header/pager cases in `CalendarSectionTest`, two of which fail on the pager as first written (`da8216b`) | Needs #70: without it the two snooze cases below fail. Run through Windows `adb`, without the Orchestrator. |
| 2026-12-31 | Instrumented suite | AVD `Pixel_10a` / 37 | partial | 33/35 on the calendar-pager branch, each case run alone after `pm clear` (the Orchestrator's `clearPackageData` equivalent); includes the calendar fling and slow-drag cases | `notificationSnoozeActionMovesDose` and `ringScreenSnoozesDose` time out waiting for the snooze; both fail the same way on `main` (`1deed98`), so not caused by the calendar change; needs investigation. The Orchestrator itself could not bind its service on this AVD. |
| 2026-12-24 | Instrumented suite | GitHub-hosted `ubuntu-24.04` / API 35 emulator | blocked | AVD did not boot: no KVM; required userdata allocation (~7.4 GB) exceeded the runner's ~6 GB free | 29-case suite including the calendar tests not executed; run on a KVM/larger runner or a local AVD. |
| 2026-12-18 | Instrumented suite | AVD `iforgor-33` (Google APIs, Android 13) / 33 | pass | 20/20; harness `66f74d8` | Pre-review harness; the API 26/35 reruns on `01cda2f` covered the harness changes. |
| 2026-12-18 | Instrumented suite | AVD `iforgor-34` (Google APIs, Android 14) / 34 | pass | 20/20; harness `66f74d8` | Pre-review harness. |
| 2026-12-19 | Instrumented suite | AVD `iforgor-26` (`sdk_gphone_x86_64`, Android 8.0) / 26 | pass | 20/20; harness `01cda2f` | All 20 cases now run; the five notification cases are no longer filtered. |
| 2026-12-19 | Instrumented suite | Pixel AVD (`sdk_gphone64_x86_64`, Android 15) / 35 | pass | 20/20; harness `01cda2f` | Orchestrator and capability-gated permission rule. |
| 2026-12-18 | Instrumented suite | AVD `iforgor-37` (Google APIs, API 37) / 37 | pass | 20/20 committed cases; harness `66f74d8` | 27/27 run including seven temporary verification fixtures; pre-review harness. |
| 2026-12-18/19 | H1 | AVD `iforgor-33` / 33 | pass | Notification 42 actions Taken, Snooze and Skip all applied and cleared | — |
| 2026-12-18/19 | H2 | AVD `iforgor-33` / 33 | partial | Default 15-minute timeout; wake lock released; auto-snoozed; notification and service ended | Audio and vibration stop were not directly observed. |
| 2026-12-18/19 | H3 | AVD `iforgor-33` / 33 | partial | Two simultaneous rings produced one service, one MediaPlayer/audio client and a merged notification | Ring deadline was not re-timed; covered by the JVM session test. |
| 2026-12-18/19 | H4 | AVD `iforgor-33` and `iforgor-34` / 33, 34 | fail | `fullscreenIntent` present when allowed, but `RingActivity` did not start; denied correctly gated | Tracked in #44; reproduce on a physical device. |
| 2026-12-20 | H4 | Pixel AVD `pixel` / 35 | partial | FULL_SCREEN custom-sound pill, screen off and keyguard showing: screen woke and `RingActivity` started; pre-fix run logged FSI suppressed by the silent notification group | Full-screen-granted variant only; permission-denied, `NOTIFICATION` style and non-API 35 variants not rerun. |
| 2026-12-18/19 | H5 | AVD `iforgor-33/34/35/37` / 33, 34, 35, 37 | partial | Two per-dose missed notifications, group metadata, distinct ids, Taken late changed only one | Two doses, not three; rendered SystemUI grouping not inspected. |
| 2026-12-18/19 | H6 | AVD `iforgor-35` / 35 | partial | After boot, fallback notification 42 with actions, no service, timeout alarm scheduled | Timeout outcome not waited; handler covered by H2. The app had to be unstopped and notification-permitted first. |
| 2026-12-18/19 | H7 | — | not run | — | Platform rejection not produced; JVM handler test only. |
| 2026-12-18/19 | H8 | AVD `iforgor-33` / 33 | pass | Timezone change left notification 42, service and MediaPlayer running | F2 duplicate dose, tracked in #43. |
| 2026-12-20 | W1 | Pixel AVD `pixel` (`sdk_gphone64_x86_64`, Android 15) / 35 | partial | empty state then next-upcoming; `updatePeriodMillis=0` | loading and unreadable-database states not captured. |
| 2026-12-20 | W2 | Pixel AVD `pixel` (`sdk_gphone64_x86_64`, Android 15) / 35 | partial | Taken while alive and with process killed by `am kill`; row advanced | Force-stop removed the widget until the app was opened. |
| 2026-12-20 | W3 | Pixel AVD `pixel` (`sdk_gphone64_x86_64`, Android 15) / 35 | pass | schedule write, 11:45 ring notification 42, widget Taken, launcher restart | API 26 target deferred; API 35 equivalent exercised. |
| 2026-12-20 | W4 | Pixel AVD `pixel` (`sdk_gphone64_x86_64`, Android 15) / 35 | partial | timezone refresh; day alarm fired 00:04:39; missed row cleared 00:04:46 | Inexact midnight delivery; simulated rather than a full day. |
| — | BK1–BK4 | — | not run | — | Export/import PR only. |
