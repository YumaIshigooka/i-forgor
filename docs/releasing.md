# Releasing

The release workflow produces a signed APK and a **draft** GitHub release.
Publishing is a separate, manual step. F-Droid and Google Play are not part of
this workflow; they use their own signing and upload paths.

## Signing key

Android app signing is self-signed. The production key is a PKCS12 keystore
created outside this repository and backed up separately; it is never stored in
Git. The signing identity is long-lived: keep the keystore and password if you
want later updates to install over this release.

The GitHub `prod` environment holds:

- `ANDROID_RELEASE_KEYSTORE_BASE64` — `base64 -w0` of the PKCS12 keystore
- `ANDROID_RELEASE_KEYSTORE_PASSWORD` — the keystore password
- `ANDROID_RELEASE_CERT_SHA256` — the release certificate's SHA-256
  fingerprint, stored as an environment **variable** (not a secret). The
  workflow requires it and compares it with the signed APK's signer.

PKCS12 uses the same password for the keystore and key, so no separate key
password secret is needed. The alias is fixed as `iforgor`.

Read the fingerprint from the production keystore with:

```bash
keytool -list -v -keystore iforgor-release.keystore -alias iforgor \
  | awk '/SHA256:/ {print $2; exit}'
```

Colons and case are ignored, so the `keytool` output can be pasted as-is. The
workflow rejects values that are not 64 hexadecimal digits.

The workflow decodes the keystore into the runner's temporary directory, signs
the release, verifies the signature and signer fingerprint, and removes the
temporary keystore. Normal PR and `main` CI builds remain unsigned.

The `prod` environment must allow deployments from `main` and from `v*` tags
(Settings → Environments → prod → Deployment branches and tags → Selected
branches and tags). "Protected branches only" blocks tag-triggered runs because
tags are not branches.

For a local signed build, set:

```bash
export ANDROID_RELEASE_KEYSTORE_FILE=/path/to/iforgor-release.keystore
export ANDROID_RELEASE_KEYSTORE_PASSWORD='...'
./gradlew assembleRelease
```

If the alias is not `iforgor`, also set `ANDROID_RELEASE_KEY_ALIAS`. Without
the keystore and password variables, `assembleRelease` remains unsigned.

## Versioning

Release tags must be `vMAJOR.MINOR.PATCH` and must point to a commit on `main`,
for example `v0.1.0`. Each component is a canonical decimal number (no leading
zeros). Deleting or force-updating a tag does not trigger a release. The
workflow derives:

- `VERSION_NAME` = `MAJOR.MINOR.PATCH`
- `VERSION_CODE` = `MAJOR * 1_000_000 + MINOR * 1_000 + PATCH`

`MINOR` and `PATCH` must be below 1000. Keep the version code increasing for
releases; Android uses it to decide whether an update can install.

## Release flow

1. Merge the change to `main` and let the normal CI check pass.
2. Create and push an annotated version tag from the `main` commit:

   ```bash
   git tag -a v0.1.0 -m "I Forgor 0.1.0"
   git push origin v0.1.0
   ```

3. The `Release` workflow verifies the tag is on `main`, runs the format, lint,
   unit-test and release build checks, signs the APK, verifies its signature
   and signer fingerprint, and creates a draft GitHub release with the APK and
   its SHA-256 checksum.
4. Review the draft release and publish it manually.

To test the signing path without creating a release, run the `Release` workflow
manually with a version such as `0.0.1`. It uses the `prod` environment
secrets, uploads a signed APK artifact, and skips release creation.
