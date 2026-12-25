# Security

## Reporting

Please use GitHub's private vulnerability reporting for this repository. Do
not open a public issue for a suspected vulnerability.

## Threat model (current)

- No `INTERNET` permission and no network SDKs.
- No accounts, cloud sync or analytics.
- Database, preferences and files are excluded from cloud backup and
  device-to-device transfer.
- The app declares only the launcher activity as exported. The merged release
  manifest also contains AndroidX's `ProfileInstallReceiver`, exported but
  protected by the system-only `android.permission.DUMP`; it exposes no app
  data.
- All SQL values are bind arguments; there is no untrusted SQL input path.
- Manual export is the only path for health data to leave the device. It writes
  plaintext JSON to a destination the user chooses through SAF; the app does not
  encrypt the backup. Imported files are untrusted input: strict UTF-8, a
  16 MiB cap, version and shape validation, bounded ids/dates/text, no custom
  sound path, a rule for every pending dose, and domain/referential checks
  (including archived pill names only on terminal rows whose pill is gone)
  happen before any local data is replaced. Custom sound URI grants are
  device-local and are not part of a backup.

Deleting a pill keeps terminal dose history and the pill's archived name by
default. Choosing **Also delete dose history** removes those rows from the local
database; earlier manual exports keep their own copies, and SQLite may retain
deleted pages in free space or the WAL until reused. Missed notifications whose
dose row is deleted are cleared on the next reconcile.

A compromised device or a rooted phone is outside the app's threat model; the
database is not encrypted beyond the OS's file-based encryption.

## Future surfaces

The alarm runtime adds `POST_NOTIFICATIONS`, exact-alarm and boot permissions,
a foreground ring service, and lock-screen-visible medication names. The ring
notification is `VISIBILITY_PRIVATE` with a generic public version; the missed
summary is private. The permission gate requests notifications, exact alarms
and full-screen access. Direct Boot is not supported: alarms are restored after
the first unlock. The backup picker, file-provider access and device checks are
tracked as BK1–BK4 in [`docs/runtime-verification.md`](docs/runtime-verification.md).

## Release signing

The release signing keystore and password live outside the repository. The
`Release` workflow reads them from the GitHub `prod` environment, writes the
keystore only to the runner's temporary directory, signs the APK, verifies its
signature and pinned signer fingerprint, then removes the keystore. Normal CI
builds remain unsigned. See
[`docs/releasing.md`](docs/releasing.md).
