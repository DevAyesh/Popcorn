package io.github.devayesh.popcorn

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged

internal val LocalVideoPriority = staticCompositionLocalOf { VideoArtwork.Priority.VISIBLE }

/**
 * Retains only a Compose bitmap subscription, not an ImageView per lazy item.
 * Remote artwork owns the surface once it arrives; late local callbacks cannot replace it.
 */
@Composable
internal fun CinemaLocalFrame(
    film: Film,
    artwork: VideoArtwork,
    needed: Boolean,
    modifier: Modifier = Modifier,
) {
    var edge by remember { mutableStateOf(0) }
    val request = Modifier.onSizeChanged {
        if (it.width > 0 && it.height > 0) edge = VideoArtwork.bucketPx(it.width, it.height)
    }
    val priority = LocalVideoPriority.current
    var local by remember(artwork, film, edge, needed) {
        mutableStateOf<Bitmap?>(
            if (needed && edge > 0) artwork.cached(film, edge, edge) else null
        )
    }
    DisposableEffect(artwork, film, edge, needed, priority) {
        val cancel = if (needed && edge > 0 && local == null) {
            artwork.subscribe(film, edge, edge, priority) { local = it }
        } else null
        onDispose { cancel?.invoke() }
    }
    val bitmap = local
    if (bitmap != null) {
        Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.then(request),
        )
    } else {
        // Keep measuring even when remote art is drawn or when no cached bitmap exists.
        Box(modifier.then(request))
    }
}
