package io.github.devayesh.popcorn

/** Signature motion timings in ms. Feature components share these interaction scales. */
internal object SignatureTiming {
    const val ScreenExitMillis = 100
    const val ScreenEnterMillis = 180
    const val LensOpenMillis = 385
    const val LensCloseMillis = 360
    const val DockMillis = 315
    const val WordmarkMillis = 670
    const val HeaderMillis = 350
    const val ThemeMillis = 540
    const val ThemeIconMillis = 300
    const val RefreshSettleMillis = 250
}
