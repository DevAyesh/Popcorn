# Popcorn Cinema artwork

`popcorn-cinema-icon.svg` is the editable artwork for the Android launcher and
native splash. It is original to this project and does not embed external images,
fonts, or brand assets. The 108-unit adaptive canvas keeps the bucket and kernels
inside the centered 66-unit safe zone.

- **Launcher:** adaptive vectors for Android 8+, round and legacy icons, and
  a transparent-stripe monochrome vector for Android 13+.
- **Splash:** the same foreground artwork without its launcher background.
  Android 12+ animates the basket and three kernels when startup timing allows;
  AndroidX supplies the static starting artwork on older Android versions.
- **In app:** a slightly enlarged foreground vector improves readability at
  app-bar size.

For icon changes, keep the SVG, launcher foreground, monochrome silhouette,
legacy icons, and the static and animated splash vectors aligned.

`popcorn-signature-wordmark.svg` is the original monoline lockup used by the
Compose launch animation and app header. Each of the seven strokes is independently
editable; the lowercase p, r and n use multiple path contours for their stems and
body strokes. Keep the SVG and the paths in `PopcornSignature.kt` in sync.
