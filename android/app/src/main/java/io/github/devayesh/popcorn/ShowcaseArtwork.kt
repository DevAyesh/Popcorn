package io.github.devayesh.popcorn

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class ShowcaseTile(
    val id: String,
    val title: String,
    val image: Bitmap? = null,
)

internal data class ShowcaseArtwork(
    val previews: List<ShowcaseTile> = emptyList(),
    val remote: Map<String, ShowcaseRemoteAsset> = emptyMap(),
)

internal data class ShowcaseRemoteAsset(val asset: ShowcaseAsset, val uri: URI)

internal suspend fun prepareShowcaseArtwork(context: Context): ShowcaseArtwork =
    runInterruptible(Dispatchers.IO) {
        runCatching {
            val json = context.assets.open("artwork.json").use { stream ->
                JSONObject(stream.readBounded(40 * 1024).toString(Charsets.UTF_8))
            }
            require(json.getInt("version") == 1)
            val entries = json.getJSONArray("assets")
            require(entries.length() <= 64)
            val assets = (0 until entries.length()).map { index ->
                val item = entries.getJSONObject(index)
                ShowcaseAsset(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    category = when (item.getString("category")) {
                        "poster" -> ShowcaseCategory.Poster
                        "preview" -> ShowcaseCategory.Preview
                        else -> error("Unknown artwork category")
                    },
                    filename = item.getString("filename"),
                    width = item.getInt("width"),
                    height = item.getInt("height"),
                    sizeBytes = item.getInt("sizeBytes"),
                    remoteUrl = item.stringOrNull("remoteUrl"),
                    localPath = item.stringOrNull("localPath"),
                )
            }
            val byIdentity = ShowcaseArtworkRules.index(assets)
            val previews = ShowcaseArtworkRules.orderedPreviews(byIdentity).mapNotNull { preview ->
                runCatching {
                    val bytes = context.assets.open(checkNotNull(preview.localPath)).use { stream ->
                        stream.readBounded(ShowcaseArtworkRules.MaxBytes)
                    }
                    decodeShowcaseBitmap(bytes, preview, preview.width)?.let {
                        ShowcaseTile(preview.id, preview.title, it)
                    }
                }.getOrNull()
            }
            val host = json.stringOrNull("uploadThingHost")
            val remote = assets.filter { it.category == ShowcaseCategory.Poster }.mapNotNull { asset ->
                ShowcaseArtworkRules.trustedUrl(asset.remoteUrl, host)?.let { asset.id to ShowcaseRemoteAsset(asset, it) }
            }.toMap()
            ShowcaseArtwork(previews, remote)
        }.getOrDefault(ShowcaseArtwork())
    }

private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)

private fun InputStream.readBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        val count = read(buffer)
        if (count < 0) break
        check(output.size() + count <= limit)
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun decodeShowcaseBitmap(bytes: ByteArray, asset: ShowcaseAsset, targetWidth: Int): Bitmap? {
    if (bytes.size != asset.sizeBytes || bytes.size < 12 ||
        String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
        String(bytes, 8, 4, Charsets.US_ASCII) != "WEBP"
    ) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth != asset.width || bounds.outHeight != asset.height) return null
    val width = targetWidth.coerceIn(96, asset.width)
    var sample = 1
    while (asset.width / (sample * 2) >= width) sample *= 2
    return BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
    )?.let { decoded ->
        if (decoded.width <= width) decoded else {
            val height = (width * asset.height / asset.width).coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, width, height, true).also {
                if (it !== decoded) decoded.recycle()
            }
        }
    }
}

/** Only first-run Compose creates this loader. No cookies, redirects, tokens, library metadata, or shared cache. */
internal class ShowcaseArtworkLoader(context: Context) {
    private val app = context.applicationContext
    private val permits = Semaphore(2)
    private val directory = File(app.cacheDir, "onboarding-posters-v1")

    private fun networkAvailable(): Boolean = runCatching {
        val manager = app.getSystemService(ConnectivityManager::class.java) ?: return false
        if (manager.isActiveNetworkMetered && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            manager.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
        ) return false
        val network = manager.activeNetwork ?: return false
        manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)

    suspend fun cached(remote: ShowcaseRemoteAsset, width: Int): Bitmap? = runInterruptible(Dispatchers.IO) {
        runCatching {
            synchronized(diskGuard) {
                val file = cacheFile(remote)
                if (!file.isFile) return@synchronized null
                val bitmap = runCatching {
                    file.inputStream().use { decodeShowcaseBitmap(it.readBounded(ShowcaseArtworkRules.MaxBytes), remote.asset, width) }
                }.getOrNull()
                if (bitmap == null) file.delete() else file.setLastModified(System.currentTimeMillis())
                bitmap
            }
        }.getOrNull()
    }

    fun canRequest(): Boolean = networkAvailable()

    suspend fun fetch(remote: ShowcaseRemoteAsset, width: Int): Bitmap? = permits.withPermit {
        runInterruptible(Dispatchers.IO) {
            runCatching {
                if (!networkAvailable()) return@runInterruptible null
                val connection = remote.uri.toURL().openConnection() as HttpsURLConnection
                connection.connectTimeout = 3500
                connection.readTimeout = 3500
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept", "image/webp")
                connection.setRequestProperty("Accept-Encoding", "identity")
                try {
                    if (connection.responseCode != 200 ||
                        connection.contentLength > ShowcaseArtworkRules.MaxBytes ||
                        connection.contentType?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT) != "image/webp"
                    ) return@runInterruptible null
                    val bytes = connection.inputStream.use { it.readBounded(ShowcaseArtworkRules.MaxBytes) }
                    val bitmap = decodeShowcaseBitmap(bytes, remote.asset, width) ?: return@runInterruptible null
                    if (Thread.currentThread().isInterrupted) return@runInterruptible null
                    writeCache(remote, bytes)
                    bitmap
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }
    }

    private fun cacheFile(remote: ShowcaseRemoteAsset): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(
            "${remote.uri}|${remote.asset.sizeBytes}".toByteArray(Charsets.UTF_8),
        )
        val name = digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        return File(directory, "$name.webp")
    }

    private fun writeCache(remote: ShowcaseRemoteAsset, bytes: ByteArray) = synchronized(diskGuard) {
        runCatching {
            directory.mkdirs()
            val cacheFile = AtomicFile(cacheFile(remote))
            val stream = cacheFile.startWrite()
            try {
                stream.write(bytes)
                cacheFile.finishWrite(stream)
            } catch (error: Exception) {
                cacheFile.failWrite(stream)
                throw error
            }
            var totalBytes = 0L
            directory.listFiles().orEmpty().filter { it.isFile }.sortedByDescending(File::lastModified)
                .forEachIndexed { index, file ->
                    totalBytes += file.length()
                    if (totalBytes > 2 * 1024 * 1024 || index >= 16) {
                        totalBytes -= file.length()
                        file.delete()
                    }
                }
        }
    }

    companion object {
        private val diskGuard = Any()
    }
}
