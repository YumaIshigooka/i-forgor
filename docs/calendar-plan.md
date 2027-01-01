# Calendar plan

**Status:** implemented 2026-12-24; merged in #61. Month paging by swipe added
2026-12-31.

The separate History screen was removed in #58. This plan replaces it with a
full-month calendar above the daily agenda, so the main screen stays the one
place for today and for looking up any date.

## Product decisions

- A full month grid sits at the top of the main screen.
- Tapping a date selects it; the calendar stays visible and the agenda below
  shows that day's doses. The default selection is today, and a **Today**
  action returns to it. There is no separate History route or daily popup.
- Today keeps the existing actionable agenda and the "Pills not due today"
  section.
- Past days show materialized doses only. No dose is invented for a past date
  (O3).
- Future days show projected occurrences from the current rules, read-only.
  "Take early" stays limited to today's future occurrences.
- Past-day edits are allowed under the normal `AlarmPolicy` rules (for example,
  taking a missed dose late). Opening a date never shows a confirmation.
  Selecting an action on a non-today dose shows a dialog naming the date and
  the change.
- The calendar can browse **all stored history**. The visible month is loaded
  on demand through the repository's inclusive date-range read; the bounded
  30-day snapshot stays in place for the main screen and widget.

## Deleted pills

The delete confirmation offers **"Also delete dose history"**, default off.

- **Off (keep history):** only `PENDING` doses are removed. Terminal doses stay
  and receive the pill's name in `doses.archived_pill_name`, so history remains
  readable after the pill row is gone (P8).
- **On (delete history):** every dose for the pill is removed in the same
  transaction as the pill and its rules. The runtime derives missed-notification
  cleanup from the persisted rows on the next reconcile.

Rows created before the archived-name column, or whose pill name was already
unavailable, render as "Deleted pill". The read rule is one module: live pill
name, then the archived name, then "Deleted pill". Archived names are legal only
on terminal doses whose pill row is gone, and imports reject contradictory
rows. Today's agenda stays current-pill only; kept deleted-pill history appears
on past calendar days.

## Read model and data access

- Keep the calendar logic pure: build one day index from the loaded doses,
  pills, rules and zone, then derive the month grid and selected-day rows from
  it. A calendar session module owns selection, navigation, month loading,
  midnight/Today rollover, refresh and non-today confirmation. `PillsScreen`
  and `CalendarSection` only render and forward actions.
- The visible month is one `dayRange(gridStart, gridEnd)` read. It returns the
  range doses plus the pills and rules from the same repository lock and read
  transaction, so a pill deletion cannot tear the cohort. Past dates use those
  rows directly; future dates use `OccurrenceResolver` over the same rules.
  Today's agenda stays snapshot-backed so its actions update immediately; range
  rows are never spliced with snapshot pills or rules.
- Reload the visible month when the repository's write generation changes, not
  only when the snapshot changes. Notification, widget and reconcile writes all
  advance that generation. Aged doses outside the snapshot do not necessarily
  change the snapshot; the month must not go stale.
- Snapshot-backed screens observe `readState` through one shared read gate and
  receive the canonical `SnapshotReads`/`CalendarReads` seam. The repository
  implements that seam directly; no forwarding adapter exists. A failed read
  keeps the last snapshot; Retry starts the shared display read. The widget
  observes the same seam. The alarm pipeline keeps `refresh()` as a barrier
  read that must see rows committed before it.
- Reuse the day read model (`DayIndex`/`DayRow`) and `AlarmPolicy` decisions.
  For a non-today selected day, the month and the selected day share one index
  and one occurrence resolver. Today's agenda remains snapshot-backed.
- Group by the stored `localDate`. `scheduledAt` remains the display/action
  instant, so a timezone move does not rewrite history.

## UI

- The month is one item in the existing `LazyColumn`: a weekday header and
  fixed six week rows built from plain `Row`s, not a nested lazy grid.
- Week start follows the locale. Month arrows navigate, and the month body is
  a horizontal pager: neighbouring months follow the finger and, on release,
  the month nearest the centre settles (a fling moves one month). Neighbouring
  and still-loading months show dates only, with no status and no "no doses"
  claim; the session loads only the settled month. The session stays the
  source of truth: arrows, Today, the date picker and rollover move the pager,
  and a settled swipe calls `showMonth`. The arrows stay the accessible path.
  Tapping the month header opens the existing `LocalDatePickerDialog` for a
  direct date jump.
- A day cell shows the date number, a selected style, a today marker, and a
  compact status summary for its doses. Status is not conveyed by colour alone;
  each cell has a full accessible description.
- Past/future selection shows a date heading and a **Today** action. Actions on
  non-today doses are confirmed with the date and the effect.
- Loading and failure states belong to the month query, with a retry. While a
  month loads, its dates-only grid shows under a thin progress bar announced as
  loading, so a fast local read does not flash a spinner; failure replaces the
  grid with the retry. An empty day says so without suggesting that history
  was lost.

## Privacy and trust notes

- The calendar exposes up to all stored dose history to anyone who can unlock
  the phone. It adds no second lock; the device lock is the access control.
- The non-today confirmation dialog is an accident guard, not authorization. It
  names the pill, date and effect, but it does not authenticate the user.
- Future days are read-only because the day read model offers no actions for
  them. The runtime still validates the mutation target; viewing a date never
  materializes a projected occurrence.
- Calendar data remains local. The feature adds no network, export, or storage
  permission.

## Suggested PR stack

1. Deleted-pill history policy: delete-time choice, archived pill name, schema
   v3 migration, backup support, and missed-notification cleanup.
2. Calendar read model with a shared day index, with pure unit tests.
3. Calendar UI, on-demand month loading, selected-day panel and non-today edit
   guardrails.
4. Instrumented coverage, runtime verification notes, and documentation
   updates.

All four items are merged. Automated calendar unit coverage runs in CI; the
manual API 35 runtime pass is recorded as blocked in
[runtime-verification.md](runtime-verification.md#calendar-checks).

## Non-goals

- Backfilling past occurrences that have no dose row.
- Editing future days or taking projected occurrences early.
- Replacing the 30-day snapshot with an unbounded one.
- Changing the `AlarmPolicy` state machine or adding bulk actions.
