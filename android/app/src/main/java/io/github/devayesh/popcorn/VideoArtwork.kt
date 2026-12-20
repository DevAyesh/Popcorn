package io.github.devayesh.popcorn

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.util.Size
import android.view.View
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** Local video previews. Subscription methods and their callbacks run on the main thread. */
internal class VideoArtwork(context: Context) {
    enum class Priority { PREFETCH, VISIBLE }

    internal data class Counters(
        val memoryHits: Long,
        val diskHits: Long,
        val videoExtractions: Long,
        val mergedRequests: Long,
        val canceledSubscriptions: Long,
        val largestWaitingCount: Int,
    )

    private data class Loaded(
        val bitmap: Bitmap? = null,
        val cached: Boolean = false,
        val extracted: Boolean = false,
        val skipped: Boolean = false,
        val persistAs: String? = null,
    )

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { work ->
        Thread(work, "Popcorn video thumbnails").apply {
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val activityManager = app.getSystemService(ActivityManager::class.java)
    private val lowRam = activityManager?.isLowRamDevice == true
    private val memoryLimit = VideoThumbnailPolicy.memoryBytes(activityManager?.memoryClass ?: 128, lowRam)
    private val cache = object : LruCache<VideoThumbnailPolicy.Key, Bitmap>(memoryLimit) {
        override fun sizeOf(key: VideoThumbnailPolicy.Key, value: Bitmap) = value.allocationByteCount
    }
    private val failures = LruCache<VideoThumbnailPolicy.Key, Long>(128)
    private val work = VideoThumbnailWork<VideoThumbnailPolicy.Key, Bitmap>()
    private val disk by lazy { diskCache(app, lowRam) }
    private val legacy = java.util.WeakHashMap<ImageView, () -> Unit>()
    private val collectCounters = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private var closed = false
    private var pumpScheduled = false
    private var memoryHits = 0L
    private var diskHits = 0L
    private var extracts = 0L
    private var merged = 0L
    private var canceled = 0L
    private var largestWaiting = 0

    fun diagnostics() = Counters(memoryHits, diskHits, extracts, merged, canceled, largestWaiting)

    fun cached(film: Film, widthPx: Int, heightPx: Int): Bitmap? =
        cache.get(cacheKey(film.uri, film.modified, film.sizeBytes, widthPx, heightPx))
            .also { if (it != null && collectCounters) memoryHits++ }

    /** Cancel on disposal, or when the relevant remote image arrives. */
    fun subscribe(
        film: Film,
        widthPx: Int,
        heightPx: Int,
        priority: Priority = Priority.VISIBLE,
        receive: (Bitmap?) -> Unit,
    ): () -> Unit = subscribe(
        cacheKey(film.uri, film.modified, film.sizeBytes, widthPx, heightPx), priority, receive,
    )

    // Retained for legacy View screens. Compose binds subscriptions instead.
    fun bind(view: ImageView, uri: Uri) {
        legacy.remove(view)?.invoke()
        val target = WeakReference(view)
        val generation = Any()
        view.tag = generation
        view.setImageDrawable(null)
        val cancel = subscribe(cacheKey(uri, 0, null, 480, 270), Priority.VISIBLE) { result ->
            target.get()?.takeIf { it.tag === generation }?.setImageBitmap(result)
        }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                val image = v as ImageView
                legacy.remove(image)?.invoke()
            }
        }
        view.addOnAttachStateChangeListener(listener)
        legacy[view] = {
            cancel()
            target.get()?.removeOnAttachStateChangeListener(listener)
        }
    }

    private fun cacheKey(uri: Uri, modified: Long, bytes: Long?, widthPx: Int, heightPx: Int) =
        VideoThumbnailPolicy.key(uri.toString(), modified, bytes,
            bucketPx(widthPx, heightPx), System.currentTimeMillis())

    private fun subscribe(
        key: VideoThumbnailPolicy.Key,
        priority: Priority,
        receive: (Bitmap?) -> Unit,
    ): () -> Unit {
        if (closed || Build.VERSION.SDK_INT < 27) {
            receive(null)
            return {}
        }
        cache.get(key)?.let {
            if (collectCounters) memoryHits++
            receive(it)
            return {}
        }
        val retryAt = failures.get(key)
        if (retryAt != null && SystemClock.elapsedRealtime() < retryAt) {
            receive(null)
            return {}
        }
        var subscribed = true
        val (token, joined) = work.subscribe(
            key, if (priority == Priority.VISIBLE) ThumbnailPriority.VISIBLE else ThumbnailPriority.PREFETCH,
        ) { bitmap -> if (subscribed) receive(bitmap) }
        if (collectCounters && joined) merged++
        schedulePump()
        if (collectCounters) largestWaiting = maxOf(largestWaiting, work.pendingCount)
        return {
            if (subscribed) {
                subscribed = false
                if (work.cancel(key, token) && collectCounters) canceled++
            }
        }
    }

    private fun schedulePump() {
        if (closed || pumpScheduled) return
        pumpScheduled = true
        main.post {
            pumpScheduled = false
            pump()
        }
    }

    private fun pump() {
        if (closed) return
        val request = work.next() ?: return
        try {
            // A second executor task isn't submitted until completion is
            // processed on main. Old prefetch jobs can't fill its queue.
            executor.execute {
                val loaded = load(request)
                main.post {
                    if (closed) return@post
                    if (collectCounters) {
                        if (loaded.cached) diskHits++
                        if (loaded.extracted) extracts++
                    }
                    if (!loaded.skipped && work.isWanted(request.key)) {
                        val bitmap = loaded.bitmap
                        if (bitmap != null) cache.put(request.key, bitmap)
                        else failures.put(request.key, SystemClock.elapsedRealtime() + 15_000L)
                    }
                    work.finish(request.key, loaded.bitmap, loaded.skipped)
                    schedulePump()
                }
                // Display the decoded preview without waiting for WebP encoding.
                // Serial execution still limits us to this write and at most
                // one submitted next request; its subscription is checked before decode.
                val bitmap = loaded.bitmap
                val id = loaded.persistAs
                if (bitmap != null && id != null && !Thread.currentThread().isInterrupted) {
                    persist(id, bitmap)
                }
            }
        } catch (_: RejectedExecutionException) {
            // Only shutdown can reject this worker; release the active key
            // instead of trapping it in the pending registry.
            work.finish(request.key, null)
        }
    }

    private fun load(request: VideoThumbnailWork.Request<VideoThumbnailPolicy.Key>): Loaded {
        val key = request.key
        if (!request.wanted.get()) return Loaded(skipped = true)
        val id = key.diskId()
        runCatching { disk.read(id) { decodeFile(it, key.edgePx) } }.getOrNull()?.let {
            return Loaded(bitmap = it, cached = true)
        }
        if (!request.wanted.get()) return Loaded(skipped = true)
        val bitmap = decodeVideo(Uri.parse(key.uri), key.edgePx) { request.wanted.get() }
        return Loaded(bitmap = bitmap, extracted = true,
            persistAs = id.takeIf { bitmap != null && request.wanted.get() })
    }

    private fun persist(id: String, bitmap: Bitmap) {
        runCatching {
            disk.write(id) { output ->
                @Suppress("DEPRECATION") // Lossy WebP on API 27–29.
                val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY
                    else Bitmap.CompressFormat.WEBP
                bitmap.compress(format, 88, output)
            }
        }
    }

    private fun decodeFile(file: File, edgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth !in 1..edgePx || bounds.outHeight !in 1..edgePx || bounds.outMimeType != "image/webp") return null
        return BitmapFactory.decodeFile(file.path)
    }

    private fun decodeVideo(uri: Uri, edgePx: Int, wanted: () -> Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT < 27) return null
        val frame = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(app, uri)
                retriever.getScaledFrameAtTime(
                    2_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edgePx, edgePx,
                )
            } finally {
                // Mandatory even when provider permissions are revoked or
                // the native call throws on a damaged video.
                retriever.release()
            }
        }.getOrNull()
        if (frame != null) return frame
        // Never fall back to a full original frame on older devices.
        return if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content" && wanted()) {
            runCatching { app.contentResolver.loadThumbnail(uri, Size(edgePx, edgePx), null) }.getOrNull()
        } else null
    }

    @Suppress("DEPRECATION")
    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> cache.trimToSize(memoryLimit / 2)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        legacy.values.toList().forEach { it() }
        legacy.clear()
        work.clear()
        executor.shutdownNow()
        main.removeCallbacksAndMessages(null)
        cache.evictAll()
        failures.evictAll()
    }

    companion object {
        fun bucketPx(widthPx: Int, heightPx: Int) = VideoThumbnailPolicy.bucketPx(widthPx, heightPx)

        private var sharedDisk: PrivateVideoThumbnailFiles? = null

        @Synchronized
        private fun diskCache(app: Context, lowRam: Boolean): PrivateVideoThumbnailFiles =
            sharedDisk ?: PrivateVideoThumbnailFiles(
                File(app.cacheDir, "video-previews-v1"),
                (if (lowRam) 64 else 96) * 1024 * 1024L,
            ).also { sharedDisk = it }
    }
}
