# Android distribution and signing

Popcorn keeps application ID `io.github.devayesh.popcorn`, R8 and release resource
shrinking. This branch prepares 3.1.1 (`versionCode` 13). This workflow does **not**
generate a key, publish a GitHub release, upload to Play, or modify Play Protect.
A production-signed release is pending owner enrollment of the trusted signing
identity and authorization of a protected run.

## What earlier users installed

These are certificate fingerprints verified from the APK files, not file
checksums. All three APKs below are developer/debug builds.

| APK | versionCode | Certificate SHA-256 |
| --- | ---: | --- |
| First phone preview (artifact 17317048183) | 1 | `0f49cbce575e13572789bc357790f934298c68656ff0a85ffbd9379337f32a66` |
| `b3d656e` preview (artifact 17359965739) | 12 | `6003eba59a8175d4becce0c5302b1cd267bae744eed683e855133942c0aea4b4` |
| `6500479` CI APK (artifact 17370970075) | 12 | `bd09a8993b7a2701fa02bc2e9fa6dff9a7cad734d8af7d837b5e1975cc313fd4` |

The ordinary Android CI build uses a runner's debug key. Its upgrade test
matches the baseline and candidate signer **within that job**, not across
independent CI runs. Packaging CI builds an **unsigned** release and bundle.
Its runtime comparator uses a disposable test identity, never production
signing. None of the three inspected previews establishes a trusted release
certificate. This does not establish that a trusted key is absent from the
owner's private systems.

## One-time setup (owner only)

1. Identify the intended durable release signer first. If a trusted release
   key already exists, recover and verify it instead of generating a
   replacement. Compare its public fingerprint against a known-good APK using
   `apksigner verify --verbose --print-certs app.apk`.
2. If none exists, explicitly approve the new identity, then generate the key
   on a trusted private computer. Example, to run only after authorization (do
   not run on a disposable CI runner):

   ```sh
   umask 077
   keytool -genkeypair -keystore /private/path/popcorn-release.p12 \
     -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000 -alias popcorn-release
   keytool -list -v -keystore /private/path/popcorn-release.p12 -alias popcorn-release
   ```

   Enter passwords interactively. Save the keystore in an encrypted primary
   vault and a separate encrypted recovery location, the credentials in a
   private password manager, and the public SHA-256 fingerprint and alias in
   release records. Test opening the backup and comparing its fingerprint
   before distribution. Never email, commit, or paste a password, keystore, or
   encoded keystore in chat. Base64 is only transport encoding; it is not
   encryption. PKCS#12 commonly uses the same password for store and key.
3. After the owner merges the reviewed workflow to the default branch,
   protect `main` with a branch rule. In GitHub Actions create the
   `android-release` environment **before** enabling signing. Allow only the
   `main` branch (no tags), require trusted reviewers, prevent self-review,
   and disallow bypass where available. Restrict workflow changes through
   branch review. Do not enable CI signing if those protections cannot be
   configured; sign offline in a trusted environment instead.
4. Put the following in the **environment secrets**, never in repository-wide
   secrets, repository files or logs:

   - `ANDROID_KEYSTORE_BASE64`: Base64 encoding of the approved binary keystore.
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

   Set environment variable `POPCORN_ANDROID_RELEASE_CERT_SHA256` to the public,
   independently verified 64-hex certificate digest (omit colons). Set
   `POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE` to the true highest version
   code distributed for this app ID across intended direct and Play channels.
   It must be at least 12; if a preview numbered 13 was already distributed,
   set it to at least 13 and bump the release version in source. When recording
   a release, increase the floor to its version **before distributing another
   build**. Never lower this number or reuse a distributed code. Increase
   `versionCode` and set a meaningful `versionName` in
   `android/app/build.gradle.kts` for each distributed update.

## Build, validate and distribute

Use **Android distribution → Run workflow** on protected `main`. Leaving
`sign` off makes the unsigned, non-installable APK and the unsigned AAB.
A checked `sign` runs a separate job after approval. It uses only the current
run's artifact and the trusted signing script; no app build or PR code runs
with secrets. The signing script checks the application ID, release build,
actual manifest version and the pinned certificate before signing, verifies
the final APK and signer, and removes the temporary keystore. No fallback
debug signer is permitted. Signing material exists only in temporary private runner storage.
The workflow uploads public distributables, not signing material.

| Artifact | Purpose |
| --- | --- |
| `popcorn-android-debug` | Development APK from ordinary CI; not a persistent update identity |
| `popcorn-android-UNSIGNED` | R8-optimized APK (not installable), unsigned upload AAB, checksums and release notes |
| `popcorn-android-SIGNED` | Verified direct-install APK, checksum, public fingerprint/version metadata and release notes; requires approved release credentials |

Before sharing an APK, compare its independently obtained SHA-256 certificate
fingerprint with the published release certificate, then verify the payload's
checksum using the provided `SHA256SUMS.txt` (or an equivalent platform SHA-256
tool). Keep Google Play Protect enabled and let it scan when requested. Signing
gives Android an update identity; it does not override any safety verdict or
guarantee that scans or prompts disappear.

On a disposable emulator or spare test device, install the previous approved
APK for the **same** release identity, populate watched history, resume state,
theme, folder access, a synthetic TMDB setting/manual match and onboarding;
then install the higher-code candidate as an update. Inspect the same state
before and after. Also perform a clean install separately. Do not uninstall an
existing user copy in order to test an install.

## Existing debug installs and recovery

Android will reject an in-place update when the package IDs match but the
certificates do not. An APK signed by a new release key cannot replace any of
the debug previews above, even with a higher version code. A normal compatible
update preserves app data and its persisted Storage Access Framework grants;
a fresh install must request folder selection again.

There is no verified Popcorn export/import path in the inspected Android app,
and the manifest opts out of Android application backup. Keep the working
installation and user data intact. If the original key is available and a
migration is needed, build a separately reviewed data export update **with
that exact old key**, test import on a spare device with synthetic data, and
verify backups before planning a migration. Without the old key or a supported
export, don't promise recovery of internal watch history, resume positions,
TMDB settings or manual matches. Local movie files live independently of the
APK, but the app's grants and settings do not. Never collect a TMDB key or
other personal settings in a migration log.

## Google Play internal testing (optional, not enrolled)

- Confirm the app's package ID in Play Console before release. Reserve a
  higher `versionCode` than every prior Play upload and distributed direct
  update for the same app.
- Make the optimized AAB with `./gradlew :app:bundleRelease` or use the unsigned
  build artifact as preparation. Sign the bundle with the registered Play
  **upload** key in a trusted environment (for example, Android Studio's
  signed-bundle flow). The AAB is not an Android installer. Do not upload the
  unsigned bundle as if it were a valid submission.
- Play App Signing verifies the upload and signs device APKs with the Play
  **app signing** key. The upload certificate is not the on-device update
  identity. If direct APK and Play versions need to replace one another,
  decide this *before* Play enrollment: keep the same app signing identity
  across channels where supported, and verify the actual APK certificates.
  If Play uses a different signing key, treat the channels as incompatible
  in-place; don't test by uninstalling a data-bearing copy.
- After separate owner authorization, add tester accounts to an internal
  testing track, upload the signed AAB, review the release, and distribute
  the opt-in link to testers. No Console setup, tester invitations,
  enrollment or rollout is part of this update.

Official references: [Android app signing](https://developer.android.com/studio/publish/app-signing),
[app versioning](https://developer.android.com/studio/publish/versioning),
[`apksigner`](https://developer.android.com/tools/apksigner),
[GitHub protected environments](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments),
[testing tracks](https://support.google.com/googleplay/android-developer/answer/9845334),
and [Play Protect](https://support.google.com/googleplay/answer/2812853).
