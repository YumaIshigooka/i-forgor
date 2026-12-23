# Calendar plan

**Status:** approved 2026-12-23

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
  on demand through the `DoseHistory` seam; the bounded 30-day snapshot stays
  in place for the main screen and widget.

## Deleted pills

The delete confirmation offers **"Also delete dose history"**, default off.

- **Off (keep history):** only `PENDING` doses are removed. Terminal doses stay
  and receive the pill's name in `doses.archived_pill_name`, so history remains
  readable after the pill row is gone (P8).
- **On (delete history):** every dose for the pill is removed in the same
  transaction as the pill and its rules. The removed dose ids are passed to the
  runtime so their missed notifications are cleared.

Rows created before the archived-name column, or whose pill name was already
unavailable, render as "Deleted pill". The read rule is one module: live pill
name, then the archived name, then "Deleted pill". Archived names are legal only
on terminal doses whose pill row is gone, and imports reject contradictory
rows. Today's agenda stays current-pill only; kept deleted-pill history appears
on past calendar days.

## Read model and data access

- Keep the calendar logic pure: a month model and a selected-day model take
  doses, pills, rules, the date, now and the zone, and return the grid plus
  status summaries. Compose only renders and forwards actions.
- The visible month is one `DoseHistory.dosesBetween(gridStart, gridEnd)` read
  through the history module (`HistoryRows`); `PillsRepository` implements that
  seam under its lock. Past dates use those rows directly; future dates use
  `OccurrenceResolver` over the current rules; today uses the live snapshot so
  actions update immediately.
- Reload the visible month after an action. Aged doses outside the snapshot do
  not necessarily change the snapshot; the month must not go stale.
- Reuse the existing Today read model and `AlarmPolicy` decisions. Generalize
  `today` into "selected day" rather than adding a parallel action policy.
- Group by the stored `localDate`. `scheduledAt` remains the display/action
  instant, so a timezone move does not rewrite history.

## UI

- The month is one item in the existing `LazyColumn`: a weekday header and
  fixed six week rows built from plain `Row`s, not a nested lazy grid.
- Week start follows the locale. Month arrows navigate; tapping the month
  header opens the existing `LocalDatePickerDialog` for a direct date jump.
- A day cell shows the date number, a selected style, a today marker, and a
  compact status summary for its doses. Status is not conveyed by colour alone;
  each cell has a full accessible description.
- Past/future selection shows a date heading and a **Today** action. Actions on
  non-today doses are confirmed with the date and the effect.
- Loading and failure states belong to the month query, with a retry; an empty
  day says so without suggesting that history was lost.

## Suggested PR stack

1. Deleted-pill history policy: delete-time choice, archived pill name, schema
   v3 migration, backup support, and missed-notification cleanup.
2. Calendar read model and on-demand month source, with pure unit tests.
3. Calendar UI, selected-day panel and non-today edit guardrails.
4. Instrumented coverage, runtime verification notes, and documentation
   updates.

## Non-goals

- Backfilling past occurrences that have no dose row.
- Editing future days or taking projected occurrences early.
- Replacing the 30-day snapshot with an unbounded one.
- Changing the `AlarmPolicy` state machine or adding bulk actions.
