package io.github.devayesh.popcorn

import java.security.MessageDigest

internal object VideoThumbnailPolicy {
    private val buckets = intArrayOf(192, 320, 480, 640, 960)
    private const val DayMillis = 86_400_000L

    fun bucketPx(widthPx: Int, heightPx: Int): Int {
        val size = maxOf(widthPx, heightPx)
        return buckets.firstOrNull { it >= size } ?: buckets.last()
    }

    fun memoryBytes(memoryClassMiB: Int, lowRam: Boolean): Int {
        val budgetMiB = if (lowRam) (memoryClassMiB / 32).coerceIn(2, 4)
            else (memoryClassMiB / 24).coerceIn(4, 16)
        return budgetMiB * 1024 * 1024
    }

    /**
     * Time/size protect against replaced files. A missing provider timestamp
     * still gets restart-persistent caching, but can't live forever for the
     * same URI and size (the provider has not supplied proof of identity).
     */
    data class Key(
        val uri: String,
        val modified: Long,
        val sizeBytes: Long?,
        val edgePx: Int,
        val fallbackEpoch: Long,
    ) {
        fun diskId(): String {
            val data = "popcorn-video-thumb-v1\n$modified\n$sizeBytes\n$edgePx\n$fallbackEpoch\n$uri"
            val digest = MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
            val alphabet = "0123456789abcdef"
            return buildString(64) {
                digest.forEach { byte ->
                    val value = byte.toInt() and 0xff
                    append(alphabet[value ushr 4]); append(alphabet[value and 15])
                }
            }
        }
    }

    fun key(uri: String, modified: Long, sizeBytes: Long?, edgePx: Int, nowMillis: Long): Key =
        Key(uri, modified.coerceAtLeast(0), sizeBytes?.takeIf { it >= 0 }, edgePx,
            if (modified > 0L) 0 else nowMillis / DayMillis)
}
