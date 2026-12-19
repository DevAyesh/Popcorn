# Popcorn Cinema for Android

## Design reference and boundaries
The macOS screenshots and source use the Film Noir palette, large media artwork,
short headings, and a player that fades controls away when they aren't needed.
The Android version keeps that identity without porting the Mac page chrome.
Native Android Views, SAF, Media3, the Android application ID, and existing
preferences are kept. The Mac UI and Tauri source are not modified.

- [Tivi](https://github.com/chrisbanes/tivi): browse shows as series and drill into seasons/episodes.
- [Next Player](https://github.com/anilbeesetti/nextplayer): put playback on the canvas and make track, speed, fit, and gesture options secondary.
- [Now in Android](https://github.com/android/nowinandroid) and [Compose samples](https://github.com/android/compose-samples): use consistent component state and adaptive navigation; use equivalent patterns in Views, without importing a Compose stack.
- [Jellyfin Android](https://github.com/jellyfin/jellyfin-android): media browsing is primary, with library controls separate from playback.
- [Android edge-to-edge guidance](https://developer.android.com/design/ui/mobile/guides/layout-and-content/edge-to-edge) and [splash guidance](https://developer.android.com/develop/ui/views/launch/splash-screen): inset interactive controls, keep one platform launch window and don't wait for network metadata.
No external app code, branding, or assets are bundled as part of this redesign.

## Decisions
- Surface roles extend the existing generated desktop palette, not the Mac source.
  Dark uses charcoal and light uses white/stone; neither uses glass. Roboto
  follows Android font scaling. Poster artwork occupies a 2:3 grid; resume
  artwork uses 16:9; wide screens move navigation to a solid rail.
- A darker red action surface keeps white button text readable. The unmodified
  dark brand red #E53946 has only about 4.2:1 against white. Cinema uses a
  brighter red for small selected text in dark mode and a darker red in light.
- Follow system is the default only if there was no explicit preference.
  Old light/dark choices and existing per-file resume positions remain in the
  same application preferences. New duration and watched data are filled only
  after playback; unknown progress is never presented as a real fraction.
- Exact, available TMDB metadata augments local media. Ambiguous groupings and
  missing metadata are not fabricated. An IMDb button is a link, not the
  source of the numeric score.
- Optional transitions follow Android’s animator setting. Android versions
  before 12 have the native starting window but not the custom platform
  splash-exit motion. Older decoding/API behavior is retained.
