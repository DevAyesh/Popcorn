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

The named reference files were not available in the task's message or Library;
the implementation uses the supplied path geometry and interaction specification.
This is not a frame-for-frame reproduction. No synthetic animation is presented
as an app recording.

## Validation

Run the normal Android Gradle workflow and device smoke suite. Use a disposable
Android emulator: the suite upgrades a pinned same-signer Popcorn 3 build,
changes device configuration, and writes temporary local media. The motion
suite records opening, navigation and theme changes and checks canceled and
committed pulls using a real local media probe. Do not infer a visual pass from
compilation or an artifact's presence; inspect the frames. Live TMDB, physical
90/120 Hz performance, and manual TalkBack remain separate checks.
