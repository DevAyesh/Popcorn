package io.github.devayesh.popcorn

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.sin

/**
 * Material's nested-scroll node owns drag resistance, reversal and release. The
 * bucket reads the same threshold fraction, so the drawing cannot arm earlier
 * than the gesture. The caller's scan state is the only loading state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PopcornRefreshLayout(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()
    val scanRunning by rememberUpdatedState(refreshing)
    val refresh by rememberUpdatedState(onRefresh)

    fun requestRefresh(): Boolean {
        if (scanRunning) return false
        refresh()
        return true
    }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { requestRefresh() },
        state = state,
        modifier = modifier.semantics {
            if (!refreshing) customActions = listOf(
                CustomAccessibilityAction("Refresh library", ::requestRefresh),
            )
        },
        indicator = {
            val fraction = if (refreshing) 1f else state.distanceFraction.coerceIn(0f, 1f)
            if (fraction > 0f) {
                PopcornPullIndicator(
                    fraction = fraction,
                    refreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .offset(y = (2f + 10f * fraction).dp),
                )
            }
        },
    ) { content() }
}

@Composable
private fun PopcornPullIndicator(fraction: Float, refreshing: Boolean, modifier: Modifier) {
    val colors = LocalCinemaColors.current
    val motionAllowed = rememberRefreshMotionAllowed()
    val cycle = if (refreshing && motionAllowed) {
        val transition = rememberInfiniteTransition(label = "Popcorn refresh kernels")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1080, easing = LinearEasing)),
            label = "Kernel lift cycle",
        )
    } else null
    val geometry = remember { RefreshBucket() }
    val segment = remember { Path() }
    val measure = remember { PathMeasure() }
    val plate = if (refreshing || fraction >= 1f) colors.elevated else colors.surface
    val access = if (refreshing) Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        stateDescription = "Refreshing library"
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    } else Modifier

    Box(
        modifier = modifier.size(48.dp).background(plate, CircleShape).then(access),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(36.dp)) {
            val factor = size.minDimension / 74f
            if (factor <= 0f) return@Canvas
            val left = (size.width - 108f * factor) / 2f
            val top = (size.height - 105f * factor) / 2f
            val line = Stroke(width = 4.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val frame = cycle?.value ?: 0f
            fun drawSegment(path: Path, from: Float, to: Float, color: Color) {
                val progress = ((fraction - from) / (to - from)).coerceIn(0f, 1f)
                if (progress == 0f) return
                if (progress >= 1f) {
                    drawPath(path, color, style = line)
                } else {
                    segment.reset()
                    measure.setPath(path, forceClosed = false)
                    measure.getSegment(0f, measure.length * progress, segment, startWithMoveTo = true)
                    drawPath(segment, color, style = line)
                }
            }
            withTransform({
                translate(left, top)
                scale(factor, factor, pivot = Offset.Zero)
            }) {
                if (refreshing) {
                    geometry.kernels.forEachIndexed { index, shape ->
                        val phase = ((frame - geometry.delays[index]) / .40f).coerceIn(0f, 1f)
                        val lift = if (cycle != null) {
                            (sin(phase * Math.PI).toFloat() * geometry.liftDp[index]).dp.toPx() / factor
                        } else 0f
                        translate(top = -lift) { drawPath(shape, geometry.cream[index]) }
                    }
                    drawPath(geometry.bucket, colors.action)
                    geometry.stripes.forEach { drawPath(it, geometry.stripeFill) }
                    drawPath(geometry.rim, geometry.rimFill)
                } else {
                    drawSegment(geometry.bucket, 0.00f, .54f, colors.accentContent)
                    geometry.kernels.forEachIndexed { index, path ->
                        drawSegment(path, .33f + .09f * index, .72f + .07f * index, colors.text)
                    }
                    geometry.stripeLines.forEachIndexed { index, path ->
                        drawSegment(path, .69f + .06f * index, .88f + .06f * index, colors.accentContent)
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberRefreshMotionAllowed(): Boolean {
    val context = LocalContext.current.applicationContext
    var allowed by remember(context) { mutableStateOf(refreshMotionAllowed(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                allowed = refreshMotionAllowed(context)
            }
        }
        val registered = runCatching {
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
            )
        }.isSuccess
        onDispose {
            if (registered) resolver.unregisterContentObserver(observer)
        }
    }
    return allowed
}

private fun refreshMotionAllowed(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
        (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

/** The same three kernel silhouettes, flared bucket and tapered stripes as popcorn_logo.xml. */
private class RefreshBucket {
    val bucket = path("M29,54 Q28.4,52 31,52 H77 Q79.6,52 79,54 L73,78 Q72,82 68,82 H40 Q36,82 35,78 Z")
    val kernels = listOf(
        path("M31,54 C26,52 25,47 28,43 C27,38 30,34 35,34 C37,32 42,33 45,36 C50,37 51,42 49,46 C52,50 48,54 43,54 Z"),
        path("M45,50 C40,48 38,43 40,39 C38,35 40,30 44,29 C45,25 50,23 54,26 C58,23 64,25 65,30 C70,32 71,36 69,40 C71,45 68,49 63,50 Z"),
        path("M64,54 C59,54 56,50 58,46 C56,41 60,36 65,36 C69,33 75,33 78,37 C82,38 84,43 81,47 C82,51 79,54 75,54 Z"),
    )
    val stripes = listOf(
        path("M36,55 H41.4 L46.7,82 H41.4 Z"),
        path("M51.2,55 H56.8 V82 H51.2 Z"),
        path("M66.6,55 H72 L66.6,82 H61.3 Z"),
    )
    val stripeLines = listOf(path("M39,57 L43,78"), path("M54,57 V78"), path("M69,57 L65,78"))
    val rim = path("M30.5,52 H77.5 Q79.8,52 79,54.5 L78.8,55.4 H29.2 L29,54.5 Q28.2,52 30.5,52 Z")
    val liftDp = floatArrayOf(2f, 3.5f, 2.7f)
    val delays = floatArrayOf(.03f, .13f, .23f)
    val cream = listOf(Color(0xFFF0CC73), Color(0xFFFFF0C6), Color(0xFFF4D987))
    val stripeFill = Color(0xFFFFF4DD)
    val rimFill = Color(0xFFC92537)

    private fun path(data: String) = PathParser().parsePathString(data).toPath()
}
