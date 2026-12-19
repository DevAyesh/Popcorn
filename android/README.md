# Popcorn for Android

An early native Kotlin companion to the desktop Popcorn app. Select a folder,
browse the videos in it and its subfolders, then play one in the built-in
Media3 player. The app remembers the selected folder and individual playback
positions. It does not move, copy or modify media files and needs no account
or network permission. Android's folder picker grants read access only to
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

This preview does not include TMDB posters, TV-season grouping, watched
tracking, library search, or desktop mpv codec parity. The desktop build is
unchanged. This project follows the repository's [GPL-3.0 license](../LICENSE).

## Desktop design on Android

The Android layout ports the Popcorn brand and the desktop component patterns
into native views: header and Home / Movies / TV Shows tabs, featured title
with Play and Details, Continue watching cards, poster grid, title search,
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
