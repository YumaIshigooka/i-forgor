# Security

## Reporting

Please use GitHub's private vulnerability reporting for this repository. Do
not open a public issue for a suspected vulnerability.

## Threat model (current)

- No `INTERNET` permission and no network SDKs.
- No accounts, cloud sync or analytics.
- Database, preferences and files are excluded from cloud backup and
  device-to-device transfer.
- Only the launcher activity is exported.
- All SQL values are bind arguments; there is no untrusted SQL input path.

A compromised device or a rooted phone is outside the app's threat model; the
database is not encrypted beyond the OS's file-based encryption.

## Future surfaces

The alarm runtime adds `POST_NOTIFICATIONS`, exact-alarm and boot permissions,
a foreground ring service, and lock-screen-visible medication names. The ring
notification is `VISIBILITY_PRIVATE` with a generic public version; the missed
summary is private. The permission gate requests notifications, exact alarms
and full-screen access. Direct Boot is not supported: alarms are restored after
the first unlock. Device verification of these paths is tracked in
[`docs/runtime-verification.md`](docs/runtime-verification.md).
