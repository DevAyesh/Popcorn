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
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Optional local previews; no networking, no disk cache, and a bounded decode queue. */
internal class VideoArtwork(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val queue = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(24), ThreadPoolExecutor.DiscardOldestPolicy()
    )
    private val cache = object : LruCache<Uri, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    fun bind(view: ImageView, uri: Uri) {
        if (Build.VERSION.SDK_INT < 27 || queue.isShutdown) return
        val cached = cache.get(uri)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        val target = WeakReference(view)
        queue.execute {
            val bitmap = cache.get(uri) ?: runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(app, uri)
                    retriever.getScaledFrameAtTime(
                        2_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 270
                    )
                } finally {
                    retriever.release()
                }
            }.getOrNull()?.also { cache.put(uri, it) }
            if (bitmap != null && !queue.isShutdown) main.post {
                if (!queue.isShutdown) target.get()?.setImageBitmap(bitmap)
            }
        }
    }

    fun close() {
        queue.shutdownNow()
        main.removeCallbacksAndMessages(null)
        cache.evictAll()
    }
}
