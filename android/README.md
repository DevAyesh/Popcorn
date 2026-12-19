# Popcorn Cinema on Android

Popcorn organizes and plays movies and episodes already on your device.
Choose a folder, browse the library and resume playback without an account.
Files are never moved, copied or uploaded. This Android preview does not change
the macOS app.

- Film Noir in three modes: Follow system, Light and Dark.
- Solid bottom navigation on phones and a rail on wider layouts.
- Artwork-first Home, Continue Watching, Movies, TV Shows and local search.
- Full-screen details and season/episode grouping for recognizable filenames.
- Media3 player with transport controls, timeline, fullscreen and playback options.
- Optional TMDB artwork for exact matches, episode-specific scores, and IMDb links.

## Build and test

Use JDK 17 and Android SDK Platform 35 with Build Tools 34.0.0.
Minimum supported Android version is 6.0 (API 23), subject to device decoder
support for individual formats.

From the repository root:

    python3 android/tools/sync_popcorn_theme.py --check
    cd android
    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

On Windows use `gradlew.bat`. The preview APK is at
`app/build/outputs/apk/debug/app-debug.apk`. To update over a previous build
without resetting settings, sign it with the same signing identity as the
installed app. Do not uninstall a library you want to preserve without first
understanding that Android removes the app's private settings.

See [design and QA notes](DESIGN.md) for references, visual direction and
verification boundaries. The Android CI workflow builds the APK and captures
real emulator evidence; its artifacts are debug previews, not public releases.

## Metadata and playback

TMDB is optional. Add a v3 key or v4 read-access token in Settings, where it is
verified before it is saved. It is kept in app-private preferences; don't put
keys in screenshots or source. TMDB gets cleaned titles, optional years and
episode numbers, not your files. Matches enrich the card with a TMDB score
only if votes exist. IMDb links go to the matching title, when present.
Local play and folder selection work without credentials. Offline viewing
doesn't remove previously cached metadata.

Playback choices cover fit, speed, fullscreen, audio tracks and supported
embedded subtitles. External subtitles, manual matching, and mpv codec parity
are not included. TV grouping uses conservative filename matching and keeps
unmatched files accessible. This repository follows [GPL-3.0](../LICENSE).
