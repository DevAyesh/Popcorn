# Popcorn 3 on Android

Popcorn turns a folder of local movies and episodes into a cinematic media library.
The Android preview replaces the Android browsing, details, search, and settings UI
with Kotlin/Jetpack Compose. It keeps the existing Media3 player and native
Android storage permissions, playback history, theme preference and TMDB key.
The macOS and Linux applications are unchanged.

- Artwork-led Home, a dedicated single-title resume layout, and responsive movie
  and TV grids with a four-tab bar or navigation rail.
- Film Noir light, dark and system appearances, with local Manrope/Inter under
  OFL and Android system fallback for other scripts.
- Full-screen details with true TMDB scores where matched, optional IMDb links,
  local season and episode lists, and expandable file information.
- Native adaptive launcher and one nonblocking, system-managed brand splash.

[Research and preservation checklist](docs/design-research.md) ·
[Launcher artwork and licenses](artwork/README.md)

## Build

Use JDK 17, Android SDK 35 and Build Tools 34.0.0. Minimum Android stays at API 23.
The debug APK is `android/app/build/outputs/apk/debug/app-debug.apk`.

From the repository root:

    python3 android/tools/sync_popcorn_theme.py --check
    cd android
    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

On Windows use `gradlew.bat`. The workflow captures actual device evidence with
Android 14 when available. Pinned baseline and current builds are signed
together for the upgrade check. APKs from separate debug runners may have
different signatures; do not uninstall an existing app if you need to preserve
its private settings.

## Local media and optional metadata

Choose a folder in Android’s system picker. Popcorn only reads the folder you
authorize. Local playback does not need an account or service. A TMDB key in
Settings is optional and stored privately; do not share it. The app sends
cleaned titles and episode numbers to TMDB only when configured, not your
video files. Ambiguous titles stay playable without an assigned rating.
IMDb links are external; their presence does not make TMDB scores IMDb scores.

## Implementation boundaries

The Compose migration retains Android Views for the existing Media3 playback
surface. Library cards render local frames in Compose. There is no second
player or separate artwork service. Editorial hierarchy and compact animated
controls use stable Material 3 primitives, not a requirement to upgrade the
platform or use unreleased Expressive components. The generated desktop-derived
palette remains intact. Desktop mpv codec parity is not implied.

## Signature motion preview

The existing Android branch now includes the optional rounded wordmark launch,
elastic floating dock, in-place circular theme reveal and gesture-driven Popcorn
refresh. See [signature motion](docs/signature-motion.md) for editable artwork,
timings, reduced-motion behavior and device testing.


## Android library and playback update

- Recognizes TV series and seasons using authorized folder names as well as
  episode filenames. Local playback and history stay tied to the original URI.
- Shows distinct TMDB series, season and episode information. **Fix match** in
  eligible Details screens stores a local selection separately from the cache.
- Adds Lens Reveal search with local, clearable recent searches; the floating
  dock remains solid and retains its elastic indicator.
- The Media3 player fills its fullscreen viewport and keeps controls out of
  system insets. Fit preserves the aspect ratio; cropping is optional.

[Android refinements](docs/android-refinements.md) ·
[TMDB matching](docs/tmdb-catalog.md) · [Playback controls](docs/playback-motion.md)

## Performance verification

See the [performance audit](docs/performance-audit.md) for measured packaging evidence,
remaining limits, and the [repeatable emulator benchmark](docs/performance-bench.md).

## Release and update compatibility

For the protected Android release workflow, signing enrollment, versioning,
APK certificate compatibility and Play internal testing, read
[Android distribution and signing](docs/release-signing.md). CI debug APKs are
not a stable signing lineage; unsigned artifacts need signing before installation.
