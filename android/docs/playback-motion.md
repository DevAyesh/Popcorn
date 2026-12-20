# Media3 playback controls

Media3 remains the playback engine. The library owns its regular system-bar
insets; the Media3 surface can occupy the whole window. Controls get a separate
stable system-bar/cutout safe area. In fullscreen, an edge swipe reveals Android
system bars temporarily. Fit preserves the encoded aspect ratio; letterboxing
in Fit is expected and is not window padding.

## Controls and scope

- Open Playback options for audio, subtitles (including a local subtitle via the
  system picker), speed, resize, rotation, locking and picture-in-picture when
  available. Popup controls are keyboard and accessibility selectable.
- Horizontal gestures preview a seek and commit once at release. Left vertical
  gestures change only this playback window's brightness; it is restored when
  leaving playback. Right vertical gestures adjust device media volume.
- Double-tap either half to seek by ten seconds. Pinch scaling affects only the
  underlying video surface, not subtitle text or UI. Press and hold during
  playback for temporary 2× speed; interruptions restore the prior speed.
- Previous, next and the episode list operate on local resolver identities, with
  numeric season/episode order. URI-level progress remains separate. Auto-next is
  optional and off by default.
- Fit/zoom/crop/stretch/original are available from Video fit. Original uses the
  video's pixel dimensions, with non-square display pixels corrected and large
  images fitted to the available screen. Reset zoom returns to Fit.
- External subtitle associations use only a system-picker-granted URI. A missing
  previously selected file is skipped. Default fit, orientation and auto-next are
  device-local preferences. Subtitle size and appearance persist as well;
  Standard size and Default style follow Android's caption preferences.
  Temporarily rotating the current session or holding
  2× does not overwrite the default choice.

## Design references

- [Next Player](https://github.com/anilbeesetti/nextplayer) and [Just (Video)
  Player](https://github.com/moneytoo/Player) describe minimal transport controls
  with audio/subtitle and gesture shortcuts.
- [AndroidX Media3 PlayerView](https://developer.android.com/media/media3/ui/playerview)
  documents the rendering and subtitle responsibilities retained here.
- [Android immersive mode](https://developer.android.com/develop/ui/views/layout/immersive)
  documents transient system bars and separating app controls from system insets.
- [VLC Android playback](https://docs.videolan.me/vlc-user/android/3.X/en/video/video_player.html)
  documents dedicated left/right touch zones and horizontal seeking. The linked
  VideoLAN source host returned an access block; its official user documentation
  was readable. No code or assets were copied from these applications.
