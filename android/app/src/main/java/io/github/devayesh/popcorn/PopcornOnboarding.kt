package io.github.devayesh.popcorn

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.async
import kotlinx.coroutines.delay

internal enum class OnboardingStep { Welcome, Folder, Tmdb }

@Composable
internal fun PopcornOnboarding(
    step: OnboardingStep,
    scanning: Boolean = false,
    folderStatus: String? = null,
    onStart: () -> Unit,
    onExplore: () -> Unit,
    onChooseFolder: () -> Unit,
    onSkipFolder: () -> Unit,
    onTmdb: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: ShowcaseArtwork? = null,
) {
    val colors = LocalCinemaColors.current
    Box(modifier.fillMaxSize().background(colors.background)) {
        when (step) {
            OnboardingStep.Welcome -> ShowcaseWelcome(artwork, onStart, onExplore)
            OnboardingStep.Folder -> ShowcaseSetup(
                index = 1,
                icon = R.drawable.cinema_folder,
                title = "Bring your library to life.",
                body = "Choose a folder containing your movies and TV shows. Popcorn will discover videos inside its subfolders.",
                primary = if (scanning) "Scanning library" else "Choose folder",
                secondary = "Skip for now",
                onPrimary = onChooseFolder,
                onSecondary = onSkipFolder,
                scanning = scanning,
                status = folderStatus,
            )
            OnboardingStep.Tmdb -> ShowcaseSetup(
                index = 2,
                icon = R.drawable.cinema_search,
                title = "Give your library more detail.",
                body = "Connect TMDB to add artwork and ratings. It’s optional, and local playback still works offline.",
                primary = "Set up TMDB",
                secondary = "Continue to Home",
                onPrimary = onTmdb,
                onSecondary = onFinish,
            )
        }
    }
}

@Composable
private fun ShowcaseWelcome(provided: ShowcaseArtwork?, onStart: () -> Unit, onExplore: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var artwork by remember(context, provided) {
        mutableStateOf(provided ?: ShowcaseArtwork())
    }
    LaunchedEffect(context, provided) {
        if (provided == null) artwork = prepareShowcaseArtwork(context)
    }
    val colors = LocalCinemaColors.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 520.dp
        val wallHeight = (maxHeight * if (compact) .57f else .68f).coerceAtMost(680.dp)
        ShowcaseWall(artwork, Modifier.fillMaxWidth().height(wallHeight))
        Box(
            Modifier.fillMaxWidth().height(wallHeight).background(
                Brush.verticalGradient(
                    0f to colors.background.copy(alpha = 0f),
                    .57f to colors.background.copy(alpha = 0f),
                    .81f to colors.background.copy(alpha = .68f),
                    1f to colors.background,
                ),
            ).clearAndSetSemantics { hideFromAccessibility() },
        )
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height((wallHeight * if (compact) .71f else .91f).coerceAtLeast(72.dp)))
            Column(
                Modifier.widthIn(max = 430.dp).fillMaxWidth().padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Your library, ready to play.",
                    style = if (compact) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displayMedium,
                    color = colors.text, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Browse your movies and shows together. Your files stay on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.secondary, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(18.dp))
                ShowcasePrimary("Get started", onStart)
                TextButton(onClick = onExplore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Explore first", color = colors.text)
                }
            }
        }
    }
}

@Composable
private fun ShowcaseSetup(
    index: Int,
    icon: Int,
    title: String,
    body: String,
    primary: String,
    secondary: String,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
    scanning: Boolean = false,
    status: String? = null,
) {
    val colors = LocalCinemaColors.current
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        val tall = maxHeight > 600.dp
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp, vertical = if (tall) 34.dp else 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(2) { n ->
                    Box(
                        Modifier.size(width = if (n + 1 == index) 26.dp else 9.dp, height = 8.dp)
                            .clip(CircleShape).background(if (n + 1 == index) colors.brandRed else colors.divider)
                            .clearAndSetSemantics { hideFromAccessibility() },
                    )
                }
            }
            Spacer(Modifier.height(if (tall) 28.dp else 18.dp))
            Box(
                Modifier.size(if (tall) 92.dp else 68.dp).clip(RoundedCornerShape(25.dp)).background(colors.elevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = colors.accentContent, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(22.dp))
            Text(title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = colors.secondary, textAlign = TextAlign.Center)
            if (scanning || !status.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (scanning) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(status ?: "Looking for videos…", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(24.dp))
            ShowcasePrimary(primary, onPrimary, enabled = !scanning)
            TextButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(secondary, color = colors.text)
            }
        }
    }
}

@Composable
private fun ShowcasePrimary(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val colors = LocalCinemaColors.current
    Button(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        colors = ButtonDefaults.buttonColors(containerColor = colors.text, contentColor = colors.background),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

private val cleanTiles = listOf(
    ShowcaseTile("clean-1", "Your movies"), ShowcaseTile("clean-2", "New to your library"),
    ShowcaseTile("clean-3", "Your TV shows"), ShowcaseTile("clean-4", "Continue watching"),
    ShowcaseTile("clean-5", "On this device"), ShowcaseTile("clean-6", "Saved for later"),
    ShowcaseTile("clean-7", "Recently modified"),
)

private data class WallSlot(val column: Int, val row: Int)
private const val Rows = 6
private val wallSlots = List(3 * Rows) { WallSlot(it / Rows, it % Rows) }
private val wallSpeed = floatArrayOf(18f, -22f, 15f)

private data class WallGeometry(val pitch: Float, val height: Float, val tileHeight: Float, val rotationMargin: Float, val dpScale: Float) {
    fun y(slot: WallSlot, seconds: Float): Float {
        val cycle = Rows * pitch
        val drift = seconds * wallSpeed[slot.column] * dpScale + slot.column * pitch * .38f
        val position = (slot.row * pitch + drift) % cycle
        return (position + cycle) % cycle - pitch
    }
    fun isNear(slot: WallSlot, seconds: Float): Boolean {
        val y = y(slot, seconds)
        return y + tileHeight >= tileHeight - rotationMargin && y < tileHeight + height + rotationMargin
    }
}

@Composable
private fun ShowcaseWall(artwork: ShowcaseArtwork, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val inForeground = rememberShowcaseForeground()
    val animate = rememberShowcaseMotion()
    var seconds by remember { mutableFloatStateOf(0f) }
    val ready = remember(artwork) { mutableStateMapOf<String, ShowcaseTile>() }
    val replacements = remember(artwork) { mutableStateMapOf<WallSlot, ShowcaseTile>() }
    val attempted = remember(artwork) { mutableSetOf<String>() }
    val loader = remember(context) { ShowcaseArtworkLoader(context) }
    val base = remember(artwork) {
        val palette = (artwork.previews + cleanTiles).take(7)
        ShowcaseArtworkRules.columns(palette)
    }
    LaunchedEffect(animate, inForeground) {
        if (!animate || !inForeground) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            seconds += ((now - last) / 1_000_000_000f).coerceIn(0f, .08f)
            last = now
        }
    }
    BoxWithConstraints(modifier.clipToBounds().clearAndSetSemantics { hideFromAccessibility() }) {
        val gap = 8.dp
        val extendedWidth = maxWidth + maxHeight * .32f + 16.dp
        val width = (extendedWidth - gap * 2) / 3
        val tileHeight = (width * 1.17f).coerceIn(118.dp, 230.dp)
        val density = LocalDensity.current
        val geometry = with(density) {
            WallGeometry((tileHeight + gap).toPx(), maxHeight.toPx(), tileHeight.toPx(),
                extendedWidth.toPx() * .13f, density.density)
        }
        val decodeWidth = with(density) { (width * .76f).roundToPx() }
        val previewIds = remember(artwork) { artwork.previews.mapTo(mutableSetOf(), ShowcaseTile::id) }
        LaunchedEffect(artwork, inForeground, animate, geometry, decodeWidth) {
            if (!inForeground || artwork.remote.isEmpty()) return@LaunchedEffect
            delay(650)
            var round = 0
            while (round < 28 && attempted.size < artwork.remote.size) {
                val near = wallSlots.filter { geometry.isNear(it, seconds) }
                    .map { slot -> base[slot.column][slot.row % base[slot.column].size].id }
                    .distinct().filter { it !in attempted && it in artwork.remote }
                // Keep at most two requests in flight; never queue the entire manifest.
                val remoteSlot = if (animate && round >= 2 && round % 2 == 0) {
                    wallSlots.filter { slot -> slot !in replacements && !geometry.isNear(slot, seconds) }
                        .minByOrNull { slot ->
                            val y = geometry.y(slot, seconds)
                            if (wallSpeed[slot.column] > 0f) {
                                if (y < geometry.tileHeight) geometry.tileHeight - y else Float.MAX_VALUE
                            } else {
                                val bottom = geometry.tileHeight + geometry.height
                                if (y > bottom) y - bottom else Float.MAX_VALUE
                            }
                        }
                } else null
                val remoteId = remoteSlot?.let {
                    artwork.remote.keys.firstOrNull { id -> id !in attempted && id !in previewIds }
                }
                val requests = (listOfNotNull(remoteId) + near).distinct().take(2)
                if (requests.isNotEmpty()) {
                    val eligible = loader.canRequest()
                    val outcomes = requests.map { id ->
                        val remote = checkNotNull(artwork.remote[id])
                        async {
                            val image = loader.cached(remote, decodeWidth) ?: if (eligible) loader.fetch(remote, decodeWidth) else null
                            Triple(id, remote, image)
                        }
                    }
                    outcomes.forEach { pending ->
                        val (id, remote, image) = pending.await()
                        if (eligible || image != null) attempted.add(id)
                        if (image != null) {
                            val display = ShowcaseTile(id, remote.asset.title, image)
                            if (id in previewIds) {
                                ready[id] = display
                            } else {
                                val stillOffscreen = remoteSlot?.takeIf { it !in replacements && !geometry.isNear(it, seconds) }
                                val safe = stillOffscreen ?: wallSlots.firstOrNull { it !in replacements && !geometry.isNear(it, seconds) }
                                if (safe != null) replacements[safe] = display
                                else attempted.remove(id) // Already decoded and cached; reconsider in a later offscreen slot.
                            }
                        }
                    }
                }
                round++
                delay(if (loader.canRequest()) 2200L else 3200L)
            }
        }
        Box(
            Modifier.align(Alignment.Center).requiredSize(extendedWidth, maxHeight + tileHeight * 2)
                .graphicsLayer { rotationZ = 9f },
        ) {
            wallSlots.forEach { slot ->
                key(slot) {
                    val strip = base[slot.column]
                    val tile = replacements[slot] ?: strip[slot.row % strip.size]
                    val companion = strip[(slot.row + 1) % strip.size]
                    MiniatureScreen(
                        tile = tile,
                        sharp = ready[tile.id],
                        companion = companion,
                        sharpCompanion = ready[companion.id],
                        kind = (slot.row + slot.column) % 4,
                        animate = animate,
                        modifier = Modifier.offset(x = (width + gap) * slot.column)
                            .requiredSize(width, tileHeight).graphicsLayer { translationY = geometry.y(slot, seconds) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniatureScreen(
    tile: ShowcaseTile,
    sharp: ShowcaseTile?,
    companion: ShowcaseTile,
    sharpCompanion: ShowcaseTile?,
    kind: Int,
    animate: Boolean,
    modifier: Modifier,
) {
    val colors = LocalCinemaColors.current
    val shell = RoundedCornerShape(12.dp)
    Column(
        modifier.clip(shell).background(colors.surface).border(1.dp, colors.divider, shell).padding(7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (kind == 0) Image(painterResource(R.drawable.popcorn_logo), null, modifier = Modifier.size(12.dp))
            Text(
                when (kind) { 0 -> "Popcorn"; 1 -> "Movies"; 2 -> "TV Shows"; else -> "Series" },
                color = colors.text, fontWeight = FontWeight.ExtraBold, fontSize = 9.sp, maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = if (kind == 0) 3.dp else 0.dp),
            )
            Icon(painterResource(R.drawable.cinema_search), null, modifier = Modifier.size(9.dp), tint = colors.secondary)
        }
        if (kind == 1 || kind == 2) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    MiniPoster(tile, sharp, animate, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    MiniCaption(tile.title)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    MiniPoster(companion, sharpCompanion, animate, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    MiniCaption(companion.title)
                }
            }
            MiniLine(.58f)
        } else {
            Row(
                Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(.44f)) {
                    MiniPoster(tile, sharp, animate, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                }
                Column(Modifier.weight(.56f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    MiniCaption(tile.title)
                    MiniLine(.82f)
                    MiniLine(.49f)
                    Box(
                        Modifier.height(12.dp).fillMaxWidth(.70f).clip(CircleShape).background(colors.action),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.cinema_play), null, modifier = Modifier.size(8.dp), tint = colors.onPrimary)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) { index ->
                    Box(Modifier.weight(1f).height(4.dp).clip(CircleShape)
                        .background(if (index == 0) colors.brandRed else colors.divider))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(colors.elevated),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(R.drawable.nav_home, R.drawable.nav_movies, R.drawable.nav_shows, R.drawable.nav_settings)
                .forEachIndexed { index, icon ->
                    Icon(
                        painterResource(icon), null, modifier = Modifier.size(8.dp),
                        tint = if (index == kind % 3) colors.accentContent else colors.secondary,
                    )
                }
        }
    }
}

@Composable
private fun MiniCaption(title: String) {
    Text(
        title, fontWeight = FontWeight.Bold, fontSize = 8.sp, lineHeight = 9.sp,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MiniLine(fraction: Float) {
    Box(Modifier.height(3.dp).fillMaxWidth(fraction).clip(CircleShape).background(LocalCinemaColors.current.divider))
}

@Composable
private fun MiniPoster(tile: ShowcaseTile, sharp: ShowcaseTile?, animate: Boolean, modifier: Modifier) {
    val colors = LocalCinemaColors.current
    Box(modifier.clip(RoundedCornerShape(5.dp)).background(colors.elevated), contentAlignment = Alignment.Center) {
        val local = tile.image
        if (local != null) {
            val preview = remember(local) { local.asImageBitmap() }
            Image(preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            val hue = when (((tile.id.hashCode() % 4 + 4) % 4)) {
                0 -> Color(0xFF45252E)
                1 -> Color(0xFF323347)
                2 -> Color(0xFF243F40)
                else -> Color(0xFF46342E)
            }
            Canvas(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(hue, colors.elevated)))) {
                drawLine(colors.divider.copy(alpha = .65f), Offset(0f, size.height * .72f),
                    Offset(size.width, size.height * .18f), strokeWidth = size.width * .055f)
                drawLine(colors.divider.copy(alpha = .42f), Offset(0f, size.height * .87f),
                    Offset(size.width, size.height * .40f), strokeWidth = size.width * .085f)
            }
            Image(painterResource(R.drawable.popcorn_logo), null, Modifier.fillMaxWidth(.40f).aspectRatio(1f))
        }
        val alpha by animateFloatAsState(
            targetValue = if (sharp?.image != null) 1f else 0f,
            animationSpec = if (animate) tween(300) else snap(), label = "Showcase poster quality",
        )
        sharp?.image?.let { bitmap ->
            val full = remember(bitmap) { bitmap.asImageBitmap() }
            Image(full, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }, contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun rememberShowcaseForeground(): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return foreground
}

@Composable
private fun rememberShowcaseMotion(): Boolean {
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    fun enabled(): Boolean = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
        (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
    var allowed by remember(resolver) { mutableStateOf(enabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { allowed = enabled() }
        }
        val registered = runCatching {
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        }.isSuccess
        onDispose { if (registered) resolver.unregisterContentObserver(observer) }
    }
    return allowed
}
