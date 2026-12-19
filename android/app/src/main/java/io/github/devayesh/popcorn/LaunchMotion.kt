package io.github.devayesh.popcorn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

/**
 * Install the existing native starting window before Activity.onCreate. On Android 12+ the
 * platform starts the short vector motion when it can; earlier releases use the same static
 * logo via AndroidX. No overlay, hold condition, I/O, or delayed content draw is added.
 */
internal fun configureCinemaLaunch(
    activity: Activity,
    light: Boolean,
    preference: String,
    fresh: Boolean,
    motionAllowed: Boolean = true,
    signatureHandoff: Boolean = false,
) {
    val splash = activity.installSplashScreen()
    // installSplashScreen applies the system-selected post theme before our persisted preference.
    activity.setTheme(if (light) R.style.PopcornLightTheme else R.style.PopcornDarkTheme)

    if (Build.VERSION.SDK_INT >= 31) {
        if (fresh && signatureHandoff) {
            // The library is already drawing the same bucket. Remove Android's
            // copy at the real first-frame handoff instead of crossfading two logos.
            splash.setOnExitAnimationListener { it.remove() }
        } else if (fresh && motionAllowed && cinemaSignatureMotionEnabled(activity)) {
            addNativeExit(activity, splash)
        }
        updateNativeStartingTheme(activity, light, preference)
    }
}

internal fun cinemaSignatureMotionEnabled(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
    else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

@RequiresApi(31)
private fun updateNativeStartingTheme(activity: Activity, light: Boolean, preference: String) {
    // Persist the override for future system starting windows. On the first upgrade from a
    // version without this override, its window may already be showing before we read prefs.
    activity.splashScreen.setSplashScreenTheme(when (preference) {
        "light", "dark" -> if (light) R.style.CinemaLightSplash else R.style.CinemaDarkSplash
        else -> Resources.ID_NULL
    })
}

@RequiresApi(31)
private fun addNativeExit(activity: Activity, splash: SplashScreen) {
    splash.setOnExitAnimationListener { provider ->
        if (!ValueAnimator.areAnimatorsEnabled() || activity.isFinishing || activity.isDestroyed) {
            provider.remove()
            return@setOnExitAnimationListener
        }
        // Some platform launches use a solid starting surface with no icon view.
        ObjectAnimator.ofFloat(provider.view, View.ALPHA, 1f, 0f).apply {
            duration = 235
            interpolator = DecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = provider.remove()
            })
            start()
        }
    }
}
