# Popcorn for Android

An early native Kotlin companion to the desktop Popcorn app. Select a folder,
browse the videos in it and its subfolders, then play one in the built-in
Media3 player. The app remembers the selected folder and individual playback
positions. It does not move, copy or modify media files and needs no account
for offline playback. Android's folder picker grants read access only to
the folder you choose. Some protected locations cannot be selected.

## Build and test

Open this directory in Android Studio, or install JDK 17 or 21, Android SDK
Platform 35 and Build Tools 34.0.0, then run from this directory:

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

On Windows, use `gradlew.bat`. The debug APK is at
`app/build/outputs/apk/debug/app-debug.apk`. Minimum Android version: 6.0
(API 23). Playback depends on the phone's audio and video codec support,
so discovery of a file does not guarantee it can play.

## Device smoke test

Use an emulator or spare device with a known-good local H.264/AAC MP4. Install
the APK, launch Popcorn, and select the folder in the system picker. Check the
list, start the video, seek, go back to the library and reopen it. Then stop
and reopen the app and confirm the folder and playback position persist. Also
check an empty folder, canceling the picker, rotation, and back navigation.
For interactive automation, [agent-device](https://github.com/callstack/agent-device)
can inspect the running app and system picker on a connected device. It is not
an app dependency.

This preview does not include TMDB manual matching, TV-season
grouping, watched tracking, or desktop mpv codec parity. The desktop build is
unchanged. This project follows the repository's [GPL-3.0 license](../LICENSE).

## Desktop design on Android

The Android layout ports the Popcorn brand and the desktop component patterns
into native views: header, floating Home / Movies / TV Shows / Settings dock (no sidebar), featured title
with Play and Details, wide Continue Watching cards with resume times, a poster grid
with type badges and a separate readable title area, title search,
settings panels, and a dark player in either app theme. It uses the existing
app icon. Thumbnails come from the selected local videos when supported;
fallback artwork uses the desktop poster palettes.

`ui/css/tokens.css` remains the source for the Film noir dark and light
palettes. If it changes, regenerate the Kotlin tokens from the repository root:

    python3 android/tools/sync_popcorn_theme.py

CI rejects stale palette tokens. Theme choice is saved on the device. The TV
Shows tab uses recognizable episode filenames (for example `S01E02` or
`1x02`); it does not fetch show metadata or group seasons. Search filters
local title names, not cast. No desktop files or account setup are needed.

## Optional TMDB and playback settings

Paste a v3 API key or v4 read access token in **Settings → TMDB**. Test or
save the key there; saving first verifies it with TMDB. You can remove it
at any time. The key is stored in app-private preferences with backup
disabled. Never share the key in a screenshot or commit.

With a saved key, Popcorn automatically looks up visible library cards and
the selected video in **Details**. It sends the cleaned title and optional
release year to TMDB over HTTPS. Unique exact matches provide artwork, a labeled TMDB rating, and a description.
Episodes use their own season and episode number (not the parent series rating).
Titles without votes show no rating. When TMDB supplies a valid IMDb ID,
Details links to that movie or episode on IMDb; these are not IMDb scores. Cached results stay available offline until Android clears
the cache; old matches are refreshed as you browse. No video files are
uploaded, and local playback still works if TMDB is unavailable. Remove the
key in Settings to stop automatic lookups.

During playback, use the 10-second skip buttons and the **Playback** menu
for speed, fit, audio tracks, supported embedded subtitles, mute, and
fullscreen. Back exits fullscreen before returning to the library. To check
resize and tracks, use a known-good clip with more than one audio track and
an embedded subtitle. External subtitle files and desktop codec parity are
not part of this preview.

Both modes use the same navigation and frosted panels, tinting the soft
highlights and surfaces against their own Film Noir palettes. The player
stays dark in either mode. The Android emulator check captures the same
library and settings in light and dark mode before delivery.

Tab content slides briefly and video cards compress on press. Both effects follow
Android's animator setting and are skipped when animations are disabled.

On a fresh launch, the Popcorn logo appears on charcoal and the name types
out below it before fading into the library. The library loads behind this
roughly 0.6-second reveal. It does not replay on a theme change, and is skipped
when Android animations are disabled. The emulator slows the reveal only to
capture intermediate frames, then tests a cold launch with animation off.
