package io.github.devayesh.popcorn

import android.graphics.Path as AndroidPath
import android.graphics.PathMeasure
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val InkWidth = 345f
private const val InkHeight = 90f
private const val InkRatio = InkWidth / InkHeight
private const val WriteStart = 200f
private const val LetterStagger = 55f
private const val LetterDuration = 370f
private const val BucketScaleDuration = 400f
private const val WordmarkHoldMillis = 500L
private val MoveDuration = SignatureTiming.HeaderMillis.toFloat()
private val LandingEase = CubicBezierEasing(0.22f, 0.62f, 0.24f, 1f)

private data class Letter(val inset: Float, val data: String)

// Match android/artwork/popcorn-signature-wordmark.svg. Small inter-letter offsets
// preserve distinct silhouettes after the rounded 13.3-unit stroke is applied.
private val Letters = listOf(
    Letter(0f, "M8 55 V4 H26 C52 4 52 36 26 36 H9"),
    Letter(5.5f, "M74 19 C49 19 49 56 74 56 C99 56 99 19 74 19"),
    Letter(8f, "M107 75 V20 M107 38 C107 13 144 13 144 38 C144 62 107 62 107 38"),
    Letter(13f, "M187 24 C174 11 154 23 158 42 Q164 64 187 51"),
    Letter(15.5f, "M219 19 C194 19 194 56 219 56 C244 56 244 19 219 19"),
    Letter(17f, "M252 55 V20 M252 37 Q254 19 271 19"),
    Letter(20f, "M284 55 V20 M284 36 C284 15 316 12 316 35 V55"),
)

private val WriteEnd = WriteStart + LetterStagger * Letters.lastIndex + LetterDuration

// Cache every contour, including the separate stems/bowls in p, r and n. Each
// freshly exposed segment uses an actual arc-length trim, not text reveals or masks.
private class SignatureInk {
    private class Glyph(letter: Letter) {
        val full = PathParser().parsePathString(letter.data).toPath()
        val contours: List<PathMeasure>
        val length: Float

        init {
            full.asAndroidPath().offset(letter.inset, 5f)
            val source = PathMeasure(full.asAndroidPath(), false)
            val result = ArrayList<PathMeasure>(2)
            var sum = 0f
            do {
                val segment = AndroidPath()
                if (source.getSegment(0f, source.length, segment, true)) {
                    val contour = PathMeasure(segment, false)
                    result += contour
                    sum += contour.length
                }
            } while (source.nextContour())
            contours = result
            length = sum
        }
    }

    private val glyphs = Letters.map(::Glyph)
    private val slice = AndroidPath()
    private val visible = slice.asComposePath()
    private val stroke = Stroke(width = 13.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    fun draw(scope: DrawScope, bounds: Rect, color: Color, elapsed: Float = Float.POSITIVE_INFINITY) = with(scope) {
        if (bounds.width <= 0f || bounds.height <= 0f) return@with
        withTransform({
            translate(bounds.left, bounds.top)
            scale(bounds.width / InkWidth, bounds.height / InkHeight, pivot = Offset.Zero)
        }) {
            glyphs.forEachIndexed { index, glyph ->
                val progress = ((elapsed - WriteStart - LetterStagger * index) / LetterDuration).coerceIn(0f, 1f)
                when {
                    progress == 1f -> drawPath(glyph.full, color, style = stroke)
                    progress > 0f -> {
                        slice.rewind()
                        var remaining = glyph.length * progress
                        for (contour in glyph.contours) {
                            if (remaining <= 0f) break
                            contour.getSegment(0f, minOf(contour.length, remaining), slice, true)
                            remaining -= contour.length
                        }
                        drawPath(visible, color, style = stroke)
                    }
                }
            }
        }
    }
}

private fun signatureColor(background: Color): Color =
    if (background.luminance() < 0.5f) Color(0xFFFFF4DD) else Color(0xFF101011)

/** The real header stays laid out during handoff; its drawing alone is hidden. */
@Composable
internal fun PopcornBrandHeader(
    modifier: Modifier = Modifier,
    onBounds: (Rect, Rect) -> Unit = { _, _ -> },
    hidden: Boolean = false,
) {
    val currentOnBounds by rememberUpdatedState(onBounds)
    var bucket by remember { mutableStateOf<Rect?>(null) }
    var word by remember { mutableStateOf<Rect?>(null) }
    fun report() {
        val iconBounds = bucket ?: return
        val wordBounds = word ?: return
        if (iconBounds.width > 0f && wordBounds.width > 0f) currentOnBounds(iconBounds, wordBounds)
    }
    val ink = remember { SignatureInk() }
    val title = stringResource(R.string.app_name)
    val foreground = signatureColor(MaterialTheme.colorScheme.background)
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = title; heading() },
        verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.popcorn_logo),
            contentDescription = null,
            modifier = Modifier.size(31.dp)
                .onGloballyPositioned { bucket = it.boundsInRoot(); report() }
                .graphicsLayer { alpha = if (hidden) 0f else 1f },
        )
        Spacer(Modifier.width(6.dp))
        Canvas(Modifier.width(88.dp).aspectRatio(InkRatio)
            .onGloballyPositioned { word = it.boundsInRoot(); report() }
            .graphicsLayer { alpha = if (hidden) 0f else 1f }) {
            ink.draw(this, Rect(Offset.Zero, size), foreground)
        }
    }
}

private fun mix(start: Rect, end: Rect, progress: Float): Rect = Rect(
    left = start.left + (end.left - start.left) * progress,
    top = start.top + (end.top - start.top) * progress,
    right = start.right + (end.right - start.right) * progress,
    bottom = start.bottom + (end.bottom - start.bottom) * progress,
)

/**
 * Draw the single in-flight brand lockup over the live library, then land on the
 * measured header artwork. A tap dismisses immediately; no work waits for this.
 */
@Composable
internal fun PopcornLaunchMotion(
    bounds: Pair<Rect, Rect>?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    landInHeader: Boolean = true,
) {
    val currentOnDone by rememberUpdatedState(onDone)
    val currentBounds by rememberUpdatedState(bounds)
    var finished by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    fun finish() {
        if (!finished) {
            finished = true
            currentOnDone()
        }
    }
    val background = MaterialTheme.colorScheme.background
    val foreground = signatureColor(background)
    val ink = remember { SignatureInk() }
    val logo = painterResource(R.drawable.popcorn_logo)
    val clock = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        clock.animateTo(WriteEnd, tween(durationMillis = WriteEnd.toInt(), easing = LinearEasing))
        kotlinx.coroutines.delay(WordmarkHoldMillis)
        clock.animateTo(WriteEnd + MoveDuration, tween(durationMillis = MoveDuration.toInt(), easing = LinearEasing))
        finish()
    }
    if (!finished) {
        Canvas(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(Unit) { detectTapGestures(onTap = { finish() }) }) {
            val elapsed = clock.value
            val land = LandingEase.transform(((elapsed - WriteEnd) / MoveDuration).coerceIn(0f, 1f))
            val dim = 1f - land
            if (dim > 0f) drawRect(background, alpha = dim)
            val iconSize = 124.dp.toPx().coerceAtMost(size.width * 0.4f)
            val nameWidth = 202.dp.toPx().coerceAtMost(size.width * 0.72f)
            val nameHeight = nameWidth / InkRatio
            val gap = 14.dp.toPx()
            val height = iconSize + gap + nameHeight
            val top = (size.height - height) / 2f
            val iconScale = 0.95f + 0.05f * (elapsed / BucketScaleDuration).coerceIn(0f, 1f)
            val startIconSize = iconSize * iconScale
            val startIcon = Rect(
                Offset((size.width - startIconSize) / 2f, top + (iconSize - startIconSize) / 2f),
                Size(startIconSize, startIconSize),
            )
            val startWord = Rect(
                Offset((size.width - nameWidth) / 2f, top + iconSize + gap),
                Size(nameWidth, nameHeight),
            )
            fun local(rect: Rect) = Rect(rect.left - origin.x, rect.top - origin.y,
                rect.right - origin.x, rect.bottom - origin.y)
            val target = currentBounds.takeIf { landInHeader }
            val landedIcon = target?.first?.let { mix(startIcon, local(it), land) } ?: startIcon
            val landedWord = target?.second?.let { mix(startWord, local(it), land) } ?: startWord
            if (landedIcon.width > 0f && landedIcon.height > 0f) {
                translate(landedIcon.left, landedIcon.top) {
                    with(logo) { draw(Size(landedIcon.width, landedIcon.height), alpha = if (target == null) dim else 1f) }
                }
            }
            ink.draw(this, landedWord, foreground.copy(alpha = if (target == null) dim else 1f), elapsed)
        }
    }
}
