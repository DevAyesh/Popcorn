package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

internal class TmdbClient {
    data class Metadata(val title: String, val year: String, val rating: Double, val description: String, val poster: Bitmap?)
    data class Response<T>(val value: T? = null, val note: String? = null)

    private val main = Handler(Looper.getMainLooper())
    private val work = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(12))
    private val validPoster = Regex("/[a-zA-Z0-9_-]{1,160}\\.(?:jpg|jpeg|png)")
    private class HttpFailure(val status: Int) : IOException()

    fun test(key: String, done: (Response<Boolean>) -> Unit) = submit(done) {
        val data = json("authentication", key)
        if (data.optBoolean("success")) Response(true, "This key works.")
        else Response(note = "TMDB did not accept this key.")
    }

    fun find(film: Film, key: String, done: (Response<Metadata>) -> Unit) = submit(done) {
        val query = TmdbQuery.title(film.name, film.episode)
        if (query.text.isBlank()) return@submit Response(note = "No usable title found in the filename.")
        val endpoint = if (film.episode) "search/tv" else "search/movie"
        val year = query.year?.let { "&year=$it" }.orEmpty()
        val results = json("$endpoint?query=${encode(query.text)}&include_adult=false$year", key).optJSONArray("results")
        val nameField = if (film.episode) "name" else "title"
        val original = if (film.episode) "original_name" else "original_title"
        val dateField = if (film.episode) "first_air_date" else "release_date"
        val normal = TmdbQuery.normalize(query.text)
        val candidates = (0 until (results?.length() ?: 0)).mapNotNull { results?.optJSONObject(it) }
            .filter { item ->
                listOf(item.optString(nameField), item.optString(original)).any { TmdbQuery.normalize(it) == normal } &&
                    (query.year == null || item.optString(dateField).startsWith(query.year.toString()))
            }
        val data = candidates.singleOrNull()
            ?: return@submit Response(note = if (candidates.isEmpty()) "No exact TMDB match. Your local video is unchanged."
                else "Multiple TMDB matches. No title was selected automatically.")
        val poster = data.optString("poster_path").takeIf(validPoster::matches)?.let { path ->
            runCatching {
                val bytes = bytes("https://image.tmdb.org/t/p/w342$path", null, 2_000_000)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
        Response(Metadata(data.optString(nameField), data.optString(dateField).take(4),
            data.optDouble("vote_average", 0.0), data.optString("overview").take(2500), poster))
    }

    private fun json(path: String, key: String): JSONObject {
        val jwt = TmdbQuery.isBearer(key)
        val separator = if ('?' in path) "&" else "?"
        val suffix = if (jwt) "" else "${separator}api_key=${encode(key)}"
        return JSONObject(String(bytes("https://api.themoviedb.org/3/$path$suffix", key.takeIf { jwt }, 1_000_000), Charsets.UTF_8))
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun bytes(url: String, bearer: String?, max: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 6_000
            connection.readTimeout = 7_000
            bearer?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            val status = connection.responseCode
            if (status !in 200..299) throw HttpFailure(status)
            return connection.inputStream.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var count = stream.read(buffer)
                while (count >= 0) {
                    if (output.size() + count > max) throw IOException("Response too large")
                    output.write(buffer, 0, count)
                    count = stream.read(buffer)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> submit(done: (Response<T>) -> Unit, request: () -> Response<T>) {
        if (work.isShutdown) return
        try {
            work.execute {
                val response = try { request() } catch (e: HttpFailure) {
                    Response(note = when (e.status) {
                        401, 403 -> "TMDB rejected the key. Check it in Settings."
                        429 -> "TMDB is busy. Try again in a little while."
                        else -> "TMDB couldn’t complete the request."
                    })
                } catch (_: Exception) {
                    Response(note = "Couldn’t reach TMDB. Local playback still works.")
                }
                main.post { if (!work.isShutdown) done(response) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            done(Response(note = "Please wait for the current TMDB request to finish."))
        }
    }

    fun close() {
        work.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }
}
