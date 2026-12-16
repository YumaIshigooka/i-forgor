# Persistence

How the app stores pills, schedules, doses and settings, and why.

## Why hand-written SQLite instead of Room

Room is Google's recommended default for Android databases, and this project
deliberately deviates:

| | Room | This project |
|---|---|---|
| Codegen | KSP/kapt | none |
| Schema | entities + exported JSON | DDL in `Db.kt` |
| Queries | compile-time checked | hand-written SQL, covered by tests |
| Migrations | `Migration` objects, auto-migrations | manual |
| APK/build | adds processor + generated code | no processor |

The original reason was build simplicity (no KSP version coupling). The cost is
real: no compile-time query checking and no schema export. If the data model
grows beyond a handful of tables, migrating to Room is the sane move. The
`P1–P31` tests are the safety net until then.

## Schema (v2)

```
pills(id, name, strength, notes, color_argb, stock_count, units_per_dose,
      sound_path, ring_style, active, created_at)
alarm_rules(id, pill_id → pills ON DELETE CASCADE, default_minutes,
            enabled, start_date, end_date)
day_overrides(rule_id → alarm_rules ON DELETE CASCADE, day_of_week, minutes)
doses(id, rule_id, pill_id, local_date, scheduled_at, status, acted_at,
      snoozed_until, auto_snooze_count, snooze_count)
```

Key decisions:

- **`doses` has no foreign key to rules or pills.** History must survive
  deleting a pill; terminal doses keep their `scheduled_at` and `pill_id`.
- **`UNIQUE(rule_id, local_date)`** makes `ensureDose` idempotent: a late alarm
  and a boot catch-up cannot create two rows for one occurrence.
- **`status` is TEXT with a CHECK**, because readable rows matter more than a
  few bytes here.
- **Times are local `LocalTime` → minutes**, dates are ISO `TEXT`, instants are
  epoch millis. This keeps DST semantics in the domain, not the database.
- **CHECK constraints** on minute-of-day, day-of-week and counters catch bad
  writes at the storage boundary.

## Indexes

- `UNIQUE(rule_id, local_date)` — dose lookup and idempotency.
- `idx_doses_local_date` — history range queries.
- `idx_doses_pill_date` — per-pill history.
- `idx_doses_status_scheduled` — pending-dose scan and ordering.
- `idx_doses_scheduled` — full history ordering and boot scans.

## Transactions and WAL

- Multi-step writes (`savePill`, `deletePill`) use
  `SQLiteDatabase.transaction { }` (KTX). A failed rule update rolls back the
  whole pill save; P5 covers it.
- `ensureDoses` materializes its whole request batch in one transaction, so a
  failed insert leaves no half-materialized boot batch (P29).
- `applyDosePlan` applies one policy pass in one transaction: stale `PENDING`
  deletes, reschedules and missed transitions, each with the same status guard
  as the single-row method. It publishes one snapshot after commit; a failed
  batch leaves no partial rows and publishes nothing (P29).
- `applyPillEdit` is the editor's write path. The repository merges the stored
  colour and stock, while presentation (ring style and sound) is explicit in the
  edit. Stored rules that the edit neither updates nor explicitly removes stay
  untouched — including unreadable rows — so an edit cannot delete evidence the
  `suspectRuleIds()` fail-safe is protecting (P28). Removing a reminder is an
  explicit rule-id list, never "whatever the form did not send".
- Every repository operation is serialized by a `Mutex`, and `readAll` runs in
  a non-exclusive transaction, so the published snapshot is never torn or
  overwritten by an older read.
- Foreign keys are enabled in `onConfigure`.
- **WAL is enabled** in the helper constructor via
  `setWriteAheadLoggingEnabled(true)`, as the SQLite performance guide
  recommends (do not run `PRAGMA journal_mode=WAL` by hand).
- Cursors are always closed with `use`.

## State transitions

The repository enforces the policy's terminal states:

- `PENDING` → `TAKEN`, `SKIPPED`, `MISSED`, or snooze
- `MISSED` → `TAKEN` or `SKIPPED` (late actions)
- `TAKEN` / `SKIPPED` are terminal

Action methods return `Boolean`: false for unknown rows or disallowed
transitions. `snooze` also returns false once the dose is no longer `PENDING`.
This prevents a stale snooze or a duplicated notification action from
rewriting history.

## Snapshot resilience and retention

`readAll` skips a corrupt pill/rule/override/dose row instead of throwing from
inside the repository lock. `Snapshot.corruptRows` keeps the total for the UI,
and the same pass records `corruptRuleIds` (corrupt rules, day overrides and
doses) and `corruptPillIds` (corrupt pills). `Snapshot.suspectRuleIds()` turns
that into the rules whose stale cleanup must pause: a corrupt rule, or any rule
of a corrupt pill. If a corrupt row cannot be attributed, `corruptUnattributed`
makes `suspectRuleIds()` return null and the runtime falls back to the old
global skip (fail safe). Unrelated stale doses are still deleted and their
snoozes cancelled, and terminal history is never touched (P28).
`ensureDoses` materializes a boot batch with one snapshot refresh (P29).

The snapshot loads only the last `DOSE_RETENTION_DAYS` (30) days of terminal
doses plus every `PENDING` dose — open or snoozed, regardless of age. Older
terminal rows stay in the database (so export/import and aged missed
notifications can still act on them) but are not loaded. One windowed read
runs after every write; `readSnapshot` is the single load seam.

The window query is two index-backed branches (pending by
`idx_doses_status_scheduled`, dated rows by `idx_doses_local_date`) instead of
an `OR`/`NOT GLOB` predicate, so the returned work is bounded and the planner
does not fall back to scanning the whole table. The trade-off is explicit:
corrupt-row detection covers the rows the window reads. A corrupt `PENDING`
dose always loads; a corrupt terminal row whose date places it outside the
window is treated like any other out-of-window row and is not counted.

## Migrations

v2 adds `idx_doses_scheduled`; the v1 → v2 upgrade only creates that index, and
`P27` opens a v1-versioned database file and upgrades it. The fixture is minimal (the index only needs `doses`), so it proves the migration path, not full-schema equality. Unknown upgrade paths still
fail loudly (P10) instead of dropping tables: a destructive fallback would
silently erase dose history. Future table/column changes need explicit steps and
the same real-v1 test pattern; do not replace this with a "drop and recreate".

## Backups

`android:allowBackup="false"`, and both `backup_rules.xml` and
`data_extraction_rules.xml` exclude the database, preferences and files for
cloud backup **and** device-to-device transfer. Health data should leave the
device only through an explicit user action (export/import, a later PR).

`allowBackup=false` alone is not enough: on Android 12+ some manufacturers still
perform D2D transfers, which is why the extraction rules exclude everything.

## Settings

`AlarmSettings` (grace, ring timeout, snooze defaults) lives in
`SharedPreferences` and is clamped on read.

DataStore is the modern recommendation for typed preferences, but this is five
integers with no async or migration needs; SharedPreferences is supported and
adds no dependency or coroutine surface. Revisit if settings grow or need
schema migration.

## Testing

- Robolectric + in-memory SQLite (`Db(context, name = null)`), SDK 26.
- `P1–P31` cover round-trips, uniqueness, snooze fields, transactional
  rollback, schema version, rule edits, pill deletion, settings, and the
  fail-loudly upgrade.
- Tests run in CI; no emulator is required for the data layer.

## References

- SQLite performance best practices (WAL, indexes, transactions) —
  https://developer.android.com/topic/performance/sqlite-performance-best-practices
- `SQLiteOpenHelper` —
  https://developer.android.com/reference/android/database/sqlite/SQLiteOpenHelper
- Save data using SQLite —
  https://developer.android.com/training/data-storage/sqlite
- Auto Backup (including the `allowBackup=false` D2D caveat) —
  https://developer.android.com/identity/data/autobackup
- Room (the recommended default we deviate from) —
  https://developer.android.com/training/data-storage/room
- DataStore (the modern preferences layer) —
  https://developer.android.com/topic/libraries/architecture/datastore
