# Popcorn signature motion

This is an interaction update to Popcorn 3. It preserves the same application
ID, storage permissions, playlists/library paths, TMDB setup and Media3 player.
It stays on the existing Android development branch in the fork. No desktop
code, reference video, or GIF is bundled.

## Interaction design

| Interaction | Implementation | Timing |
|---|---|---|
| Opening wordmark | Seven vector letter paths with rounded strokes; contours are trimmed by path length, not by text opacity. Editable artwork: [Popcorn wordmark SVG](../artwork/popcorn-signature-wordmark.svg). | Starts at 100 ms, with a 45 ms letter stagger and 330 ms per letter. |
| Into the header | One visible bucket and wordmark fly from the centered opening into the Compose-measured header coordinates. The destination reserves size while hidden; the native starting window isn't held for media. | Flight starts around 800 ms and lasts 350 ms. Tap or Back can skip it. |
| Dock and destinations | Opaque floating capsule on phone. Two measured springs draw one retargetable red shape, and only the active item expands its label. Very large text can use the compact icon fallback with full TalkBack labels; expanded screens retain the rail. | Content moves 24 dp and fades over 290 ms. Indicator settling depends on travel and spring retargeting. |
| Theme reveal | Previous frame in bounded memory, clipped away from the actual tap; one live Compose tree underneath. Light and Dark persist without re-creating the Activity. The sun/moon glyph morphs in Compose. | Wipe 540 ms; theme glyph 300 ms. Switch directly if a credential is being edited or motion is off. |
| Pull to refresh | Gesture fraction trims the bucket, rim, stripes and three kernels. Reversing the gesture reverses the drawing. A committed pull runs the existing local scan; kernel movement stops when the scan ends. | Pull advances at finger speed. Settle follows the platform pull state. |

The supplied outline, first opening (Into the Header), second dock concept
(Elastic Stretch), and circular wipe were compared with the rendered app.
The implementation follows the supplied geometry and timing rather than bundling
or replaying those assets.

## Verified on Android 14

[CI run 50567231631](https://github.com/DevAyesh/Popcorn/actions/runs/50567231631) tested `43b52c6` on a Pixel 6
emulator. [Before/after screenshots, recordings, and the smoke report](https://github.com/DevAyesh/Popcorn/actions/runs/50567231631/artifacts/17342412588)
come from that run. The launch recordings use a 3× animator scale to make
intermediate frames easier to see.

| Result | Scope |
|---|---|
| PASS | Palette parity, Gradle unit tests, lint, debug APK build. |
| PASS | Same-run, same-signer upgrade preserved SAF folder access, explicit theme and playback history. |
| PASS | Both cold launches reached the library; recorded wordmark strokes and continuous landing into the measured header. |
| PASS | Four destinations, direct and reverse navigation, and rapid retargeting. Recording shows the connected red indicator stretching across the dock. |
| PASS | Touch-origin light/dark wipes in both directions, persisted selection, and Follow System. |
| PASS | A canceled pull did not scan in the new file; a committed pull imported it. The accessible refresh action removed the deleted probe. The recording shows the bucket indicator on the pull. |
| PASS | Startup, navigation, theme and manual refresh with animation scale zero. Offline playback, resume, seek, controls, search, malformed-video recovery, empty state, and seven layout profiles also passed. |
| NOT RUN / NOT ISOLATED | Live TMDB credentials, manual TalkBack, physical-device refresh-rate profiling, compatibility with a previously distributed debug APK, and visual confirmation of the repeating kernels during a deliberately sustained scan. |

Use a disposable emulator for the smoke suite: it installs the pinned baseline,
changes device configuration, writes temporary media and clears app data for
the fresh-install check.
