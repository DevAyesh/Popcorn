package io.github.devayesh.popcorn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.Resources
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi

/**
 * Keep the system's starting window and animate its exit; never add a second overlay. Explicit
 * preferences override the next Android 12+ starting window; system mode clears the override.
 * On older Android versions the native theme-colored window hands off to the activity unchanged.
 */
internal fun configureCinemaLaunch(
    activity: Activity,
    light: Boolean,
    preference: String,
    fresh: Boolean,
    motionAllowed: Boolean = true,
) {
    if (Build.VERSION.SDK_INT >= 31) {
        configurePlatformSplash(activity, light, preference, fresh, motionAllowed)
    }
}

@RequiresApi(31)
private fun configurePlatformSplash(
    activity: Activity,
    light: Boolean,
    preference: String,
    fresh: Boolean,
    motionAllowed: Boolean,
) {
    val splash = activity.splashScreen
    if (fresh && motionAllowed && ValueAnimator.areAnimatorsEnabled()) {
        splash.setOnExitAnimationListener { view ->
            if (!ValueAnimator.areAnimatorsEnabled() || activity.isFinishing || activity.isDestroyed) {
                view.remove()
                return@setOnExitAnimationListener
            }
            val effects = mutableListOf<Animator>(ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0f))
            view.iconView?.let { icon ->
                effects += ObjectAnimator.ofFloat(icon, View.SCALE_X, 1f, 1.045f)
                effects += ObjectAnimator.ofFloat(icon, View.SCALE_Y, 1f, 1.045f)
            }
            AnimatorSet().apply {
                playTogether(effects)
                duration = 300
                interpolator = DecelerateInterpolator()
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = view.remove()
                })
                start()
            }
        }
    }

    // On the first upgrade from the old preview, the starting window may already be visible before
    // we can recover the previous preference. The system uses the corrected theme next launch.
    splash.setSplashScreenTheme(when (preference) {
        "light", "dark" -> if (light) R.style.CinemaLightSplash else R.style.CinemaDarkSplash
        else -> Resources.ID_NULL
    })
}
