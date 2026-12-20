package io.github.devayesh.popcorn

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoThumbnailCacheTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun bucketBoundsAndCacheIdentityAccountForReplacement() {
        val uri = "content://preview/private/recording.mp4"
        val a = VideoThumbnailPolicy.key(uri, 7, 8921, 480, 0)
        assertEquals(a, VideoThumbnailPolicy.key(uri, 7, 8921, 480, 86_400_001))
        assertNotEquals(a.diskId(), VideoThumbnailPolicy.key(uri, 8, 8921, 480, 0).diskId())
        assertNotEquals(a.diskId(), VideoThumbnailPolicy.key(uri, 7, 8922, 480, 0).diskId())
        assertNotEquals(a.diskId(), VideoThumbnailPolicy.key(uri, 7, 8921, 640, 0).diskId())
        assertFalse(a.diskId().contains("recording"))
        assertEquals(64, a.diskId().length)
        val unknown = VideoThumbnailPolicy.key(uri, 0, null, 480, 0)
        assertNotEquals(unknown, VideoThumbnailPolicy.key(uri, 0, null, 480, 86_400_001))
        assertEquals(320, VideoThumbnailPolicy.bucketPx(201, 312))
        assertEquals(960, VideoThumbnailPolicy.bucketPx(1920, 1080))
        assertTrue(VideoThumbnailPolicy.memoryBytes(128, true) < VideoThumbnailPolicy.memoryBytes(128, false))
    }

    @Test fun cacheReopensAndEvictsOldestUntouchedImageWithinBudget() {
        val directory = temp.newFolder()
        var time = 1_000_000_000L
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val c = "c".repeat(64)
        var cache = PrivateVideoThumbnailFiles(directory, maxBytes = 8, now = { time })
        cache.write(a) { it.write("aaaa".toByteArray()); true }
        time += 1
        cache.write(b) { it.write("bbbb".toByteArray()); true }
        time += 31 * 60_000
        assertEquals("aaaa", cache.read(a, File::readText))
        cache = PrivateVideoThumbnailFiles(directory, maxBytes = 8, now = { time })
        assertEquals("aaaa", cache.read(a, File::readText))
        time += 1
        cache.write(c) { it.write("cccc".toByteArray()); true }
        assertNull(cache.read(b, File::readText))
        assertEquals("cccc", cache.read(c, File::readText))
        assertEquals(8L, directory.listFiles()!!.sumOf(File::length))
    }

    @Test fun failedWriteLeavesNoFileAndInvalidDataIsEvicted() {
        val directory = temp.newFolder()
        val cache = PrivateVideoThumbnailFiles(directory, maxBytes = 8)
        val key = "d".repeat(64)
        cache.write(key) { it.write("broken".toByteArray()); false }
        assertTrue(directory.listFiles()!!.isEmpty())
        cache.write(key) { it.write("broken".toByteArray()); true }
        assertNull(cache.read<String>(key) { null })
        assertTrue(directory.listFiles()!!.isEmpty())
    }
}
