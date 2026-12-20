package io.github.devayesh.popcorn

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Worker-thread only. An in-memory LRU index avoids a directory sort on each write. */
internal class PrivateVideoThumbnailFiles(
    private val directory: File,
    private val maxBytes: Long,
    private val maxEntries: Int = 1536,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val bytes: Long, var touched: Long)
    private val entries = LinkedHashMap<String, Entry>(64, 0.75f, true)
    private var total = 0L
    private var initialized = false

    init { require(maxBytes > 0 && maxEntries > 0) }

    @Synchronized
    fun <T> read(key: String, decode: (File) -> T?): T? {
        ensureLoaded()
        val entry = entries[key] ?: return null
        val file = file(key)
        val value = try { decode(file) } catch (_: IOException) { null }
        if (value == null) {
            remove(key)
            return null
        }
        val time = now()
        if (time - entry.touched >= 30 * 60 * 1000L && file.setLastModified(time)) {
            entry.touched = time
        }
        return value
    }

    @Synchronized
    fun write(key: String, encode: (OutputStream) -> Boolean) {
        ensureLoaded()
        if (key in entries) return
        if (!directory.isDirectory && !directory.mkdirs()) return
        val tmp = try { File.createTempFile("thumb-", ".tmp", directory) } catch (_: IOException) { return }
        try {
            if (!tmp.outputStream().buffered().use(encode)) return
            val size = tmp.length()
            if (size == 0L || size > maxBytes) return
            if (!trimTo(maxBytes - size, maxEntries - 1)) return
            val dest = file(key)
            // Same-directory rename makes only the completed image visible.
            if (tmp.renameTo(dest)) {
                val time = now()
                dest.setLastModified(time)
                entries[key] = Entry(size, time)
                total += size
            }
        } catch (_: IOException) {
            // Disk is only a cache: the request still succeeds in memory.
        } finally {
            tmp.delete()
        }
    }

    private fun ensureLoaded() {
        if (initialized) return
        initialized = true
        val files = directory.listFiles() ?: return
        files.filter { it.name.startsWith("thumb-") && it.name.endsWith(".tmp") }.forEach { it.delete() }
        for (file in files.filter { it.isFile && FileName.matches(it.name) }.sortedBy(File::lastModified)) {
            val size = file.length()
            entries[file.name.removeSuffix(Extension)] = Entry(size, file.lastModified())
            total += size
        }
        trimTo(maxBytes, maxEntries)
    }

    private fun file(key: String): File {
        require(KeyName.matches(key))
        return File(directory, key + Extension)
    }

    private fun remove(key: String): Boolean {
        val entry = entries[key] ?: return true
        val file = file(key)
        if (file.exists() && !file.delete()) return false
        entries.remove(key)
        total -= entry.bytes
        return true
    }

    private fun trimTo(bytes: Long, count: Int): Boolean {
        while (total > bytes || entries.size > count) {
            val eldest = entries.keys.firstOrNull() ?: break
            if (!remove(eldest)) return false
        }
        return true
    }

    private companion object {
        const val Extension = ".webp"
        val KeyName = Regex("[a-f0-9]{64}")
        val FileName = Regex("[a-f0-9]{64}\\.webp")
    }
}
