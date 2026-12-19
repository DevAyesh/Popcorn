package io.github.devayesh.popcorn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.app.Activity
import android.view.animation.DecelerateInterpolator
import androidx.annotation.RequiresApi

/** Animate the existing system splash out without delaying the activity's first frame. */
@RequiresApi(31)
internal fun installSplashExit(activity: Activity) {
    activity.splashScreen.setOnExitAnimationListener { splash ->
        if (!ValueAnimator.areAnimatorsEnabled()) {
            splash.remove()
        } else {
            val effects = mutableListOf<Animator>(ObjectAnimator.ofFloat(splash, View.ALPHA, 1f, 0f))
            splash.iconView?.let { icon ->
                effects += ObjectAnimator.ofFloat(icon, View.SCALE_X, 1f, 1.15f)
                effects += ObjectAnimator.ofFloat(icon, View.SCALE_Y, 1f, 1.15f)
            }
            AnimatorSet().apply {
                playTogether(effects)
                duration = 280
                interpolator = DecelerateInterpolator()
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = splash.remove()
                })
                start()
            }
        }
    }
}
