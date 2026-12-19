package io.github.devayesh.popcorn

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Optional local previews; no networking, no disk cache, and a bounded decode queue. */
internal class VideoArtwork(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val queue = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(24)
    )
    private val cache = object : LruCache<Uri, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    // Main-thread subscriber lists avoid decoding the same local clip twice when
    // featured artwork, the grid and Continue Watching share a title.
    private val pending = mutableMapOf<Uri, MutableList<WeakReference<ImageView>>>()

    fun bind(view: ImageView, uri: Uri) {
        if (Build.VERSION.SDK_INT < 27 || queue.isShutdown) return
        view.tag = uri
        cache.get(uri)?.let {
            view.setImageBitmap(it)
            return
        }
        val target = WeakReference(view)
        pending[uri]?.let {
            it.removeAll { waiter -> waiter.get() == null }
            if (it.size < 16) it.add(target)
            return
        }
        pending[uri] = mutableListOf(target)
        try {
            queue.execute {
                val bitmap = runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(app, uri)
                        retriever.getScaledFrameAtTime(
                            2_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270
                        )
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
                if (!queue.isShutdown) main.post {
                    val waiting = pending.remove(uri).orEmpty()
                    if (!queue.isShutdown && bitmap != null) {
                        cache.put(uri, bitmap)
                        waiting.forEach { it.get()?.takeIf { image -> image.tag == uri }?.setImageBitmap(bitmap) }
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            pending.remove(uri)
        }
    }

    fun close() {
        queue.shutdownNow()
        main.removeCallbacksAndMessages(null)
        pending.clear()
        cache.evictAll()
    }
}
