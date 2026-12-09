# Runtime verification (H1–H5)

**Status: not run on a device yet.** This is the manual matrix for the Android
runtime foundation. A result is not a claim until it is filled in here with the
device, API level and outcome.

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
| H3 | Fire a second pill at the same time while ringing | one audio stream; the notification lists/merges both doses |
| H4 | `FULL_SCREEN` pill vs `NOTIFICATION` pill, full-screen permission granted/denied | full-screen RingActivity when allowed; heads-up notification when denied |
| H5 | Miss two doses, then a third | visually grouped per-dose notifications; Taken late/Skip affects only that dose |
| H6 | Boot/permission fallback with no service | dismissible notification with actions; AlarmManager timeout auto-snoozes or marks missed |

## Permission and lifecycle checks

- `POST_NOTIFICATIONS` denied → permission gate explains, then grant → actions appear.
- Exact-alarm denied → inexact fallback; grant via the gate and the
  `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` receiver re-arms.
- Boot during grace (`BOOT_COMPLETED`) → no mediaPlayback FGS; a
  system-sound ring notification is posted instead.
- Time zone change and time set → alarms re-armed for the new zone.
- Device idle/Doze → exact alarm fires; inexact fallback may be late.
- Lock screen → generic public version and a redacted ring screen; pill names hidden, screenshot blocked.
- Force-stop → alarms are cancelled by Android; opening the app re-arms them.
- Direct Boot → not supported; alarms return after the first unlock.

## Result log

| Date | Device | API | Case | Result | Notes |
|---|---|---|---|---|---|
| — | — | — | — | not run | foundation PR only |
