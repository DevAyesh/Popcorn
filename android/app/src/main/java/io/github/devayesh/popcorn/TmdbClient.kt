package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.util.LruCache
import java.io.File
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

internal class TmdbClient(cacheDirectory: File) {
    data class Metadata(
        val title: String, val year: String, val rating: Double?, val description: String,
        val poster: Bitmap?, val imdbId: String?
    )
    data class Response<T>(val value: T? = null, val note: String? = null)

    private val main = Handler(Looper.getMainLooper())
    private val work = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(12))
    private val validPoster = Regex("/[a-zA-Z0-9_-]{1,160}\\.(?:jpg|jpeg|png)")
    private class HttpFailure(val status: Int) : IOException()
    private val disk = TmdbDiskCache(cacheDirectory)
    private data class Memory(val response: Response<Metadata>, val retryAt: Long)
    private val memory = object : LruCache<String, Memory>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Memory) = (value.response.value?.poster?.byteCount ?: 0) + 6000
    }
    private val pending = mutableMapOf<String, MutableList<(Response<Metadata>) -> Unit>>()
    @Volatile private var generation = 0
    @Volatile private var blockedUntil = 0L

    fun invalidate() {
        generation++
        blockedUntil = 0L
        pending.clear()
        memory.evictAll()
    }

    fun test(key: String, done: (Response<Boolean>) -> Unit) = submit(done) {
        val data = json("authentication", key)
        if (data.optBoolean("success")) Response(true, "This key works.")
        else Response(note = "TMDB did not accept this key.")
    }

    fun find(film: Film, key: String, done: (Response<Metadata>) -> Unit) {
        val query = TmdbQuery.title(film.name, film.episode)
        if (query.text.isBlank()) {
            done(Response(note = "No usable title found in the filename."))
            return
        }
        val episode = if (film.episode) TmdbQuery.episodeOf(film.name) else null
        val id = TmdbRefreshPolicy.identity(film.episode, query, episode)
        val now = System.currentTimeMillis()
        memory.get(id)?.takeIf { now < it.retryAt }?.let { done(it.response); return }
        pending[id]?.let {
            if (it.size < 16) it.add(done)
            return
        }
        if (pending.size >= TmdbRefreshPolicy.MAX_PENDING) {
            done(Response(note = "Still loading other titles. Reopen Details in a moment to retry."))
            return
        }
        pending[id] = mutableListOf(done)
        val requestGeneration = generation
        submit({ response: Response<Memory> ->
            if (requestGeneration == generation) {
                val value = response.value
                if (value != null) memory.put(id, value)
                pending.remove(id)?.forEach { it(value?.response ?: Response(note = response.note)) }
            }
        }) {
            val saved = disk.read(id)
            val fetched = System.currentTimeMillis()
            val result = when {
                requestGeneration != generation -> Memory(Response(note = "TMDB settings changed."), fetched)
                saved != null && TmdbRefreshPolicy.fresh(saved.fetched, fetched) ->
                    Memory(Response(saved.value), saved.fetched + TmdbRefreshPolicy.FRESH_MS)
                blockedUntil > fetched ->
                    Memory(Response(saved?.value, "TMDB lookups are paused. Check the key or try again later."), blockedUntil)
                else -> {
                    val online = try {
                        lookup(query, episode, key)
                    } catch (e: HttpFailure) {
                        if (requestGeneration == generation && e.status in setOf(401, 403, 429)) {
                            blockedUntil = fetched + TmdbRefreshPolicy.RETRY_MS
                        }
                        Response(note = if (e.status in 401..403) "TMDB rejected this key. Check Settings."
                            else "TMDB couldn’t refresh this title right now.")
                    } catch (_: Exception) {
                        if (requestGeneration == generation) blockedUntil = fetched + TmdbRefreshPolicy.RETRY_MS
                        Response(note = "Couldn’t reach TMDB. Local playback still works.")
                    }
                    val metadata = online.value
                    if (metadata != null) {
                        if (requestGeneration == generation) disk.write(id, metadata, fetched)
                        Memory(online, fetched + TmdbRefreshPolicy.FRESH_MS)
                    } else Memory(Response(saved?.value, online.note), fetched +
                        if (online.note?.startsWith("No exact") == true || online.note?.startsWith("Multiple") == true)
                            TmdbRefreshPolicy.FRESH_MS else TmdbRefreshPolicy.RETRY_MS)
                }
            }
            Response(result)
        }
    }

    private fun lookup(query: TmdbQuery.Title, episode: TmdbQuery.Episode?, key: String): Response<Metadata> {
        val tv = episode != null
        val endpoint = if (tv) "search/tv" else "search/movie"
        val year = query.year?.let { "&year=$it" }.orEmpty()
        val results = json("$endpoint?query=${encode(query.text)}&include_adult=false$year", key).optJSONArray("results")
        val nameField = if (tv) "name" else "title"
        val original = if (tv) "original_name" else "original_title"
        val dateField = if (tv) "first_air_date" else "release_date"
        val normal = TmdbQuery.normalize(query.text)
        val candidates = (0 until (results?.length() ?: 0)).mapNotNull { results?.optJSONObject(it) }
            .filter { item ->
                listOf(item.optString(nameField), item.optString(original)).any { TmdbQuery.normalize(it) == normal } &&
                    (query.year == null || item.optString(dateField).startsWith(query.year.toString()))
            }
        val match = candidates.singleOrNull()
            ?: return Response(note = if (candidates.isEmpty()) "No exact TMDB match. Your local video is unchanged."
                else "Multiple TMDB matches. No title was selected automatically.")
        val id = match.optInt("id").takeIf { it > 0 } ?: return Response(note = "Missing TMDB title ID.")
        val path = if (episode == null) "movie/$id" else "tv/$id/season/${episode.season}/episode/${episode.number}"
        val data = json("$path?append_to_response=external_ids", key)
        if (episode != null && (data.optInt("season_number", -1) != episode.season ||
                data.optInt("episode_number", -1) != episode.number)) {
            return Response(note = "No exact TMDB episode match.")
        }
        val imagePath = data.optString(if (tv) "still_path" else "poster_path").takeIf(validPoster::matches)
            ?: match.optString("poster_path").takeIf(validPoster::matches)
        val poster = imagePath?.let {
            runCatching {
                val bytes = bytes("https://image.tmdb.org/t/p/w342$it", null, 2_000_000)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
        val imdb = TmdbQuery.imdbId(data.optJSONObject("external_ids")?.optString("imdb_id").orEmpty())
            ?: if (!tv) TmdbQuery.imdbId(data.optString("imdb_id")) else null
        return Response(Metadata(data.optString(nameField), data.optString(if (tv) "air_date" else dateField).take(4),
            TmdbQuery.rating(data.optDouble("vote_average"), data.optInt("vote_count")),
            data.optString("overview").take(2500), poster, imdb))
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
