package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

internal class TmdbClient(cacheDirectory: File, manualMatchFile: File) {
    data class CastCredit(val name: String, val character: String?)
    data class Metadata(
        val title: String, val year: String, val rating: Double?, val description: String,
        val poster: Bitmap?, val imdbId: String?,
        val backdrop: Bitmap? = null,
        val genres: List<String> = emptyList(),
        val runtimeMinutes: Int? = null,
        val cast: List<CastCredit> = emptyList(),
        val airDate: String = "",
    )
    data class Response<T>(val value: T? = null, val note: String? = null, val manual: Boolean = false)
    data class ManualCandidate(val result: TmdbCatalog.Candidate, val poster: Bitmap?)

    private val main = Handler(Looper.getMainLooper())
    // One bounded worker serializes local-scope resolution, cache and manual writes.
    private val work = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(12))
    private val validImagePath = Regex("/[a-zA-Z0-9_-]{1,160}\\.(?:jpg|jpeg|png)")
    private class HttpFailure(val status: Int, val retryMs: Long) : IOException()
    private class Abandoned : IOException()
    private val disk = TmdbDiskCache(cacheDirectory)
    private val manual = TmdbManualMatches(manualMatchFile)
    private data class Memory(val response: Response<Metadata>, val retryAt: Long)
    private data class NoMatch(val note: String, val at: Long)
    private class Unresolved(val messageForUser: String) : IOException()
    private data class CachedSeason(val payload: JSONObject, val at: Long) {
        val episodes by lazy(LazyThreadSafetyMode.NONE) {
            val rows = payload.optJSONArray("episodes")
            val indexed = mutableMapOf<Int, JSONObject>()
            val duplicates = mutableSetOf<Int>()
            val season = payload.optInt("season_number", -1)
            for (index in 0 until minOf(rows?.length() ?: 0, 250)) {
                val row = rows?.optJSONObject(index) ?: continue
                val number = row.optInt("episode_number", -1)
                if (row.optInt("id") > 0 && row.optInt("season_number", -1) == season && number > 0) {
                    if (indexed.put(number, row) != null) duplicates += number
                }
            }
            duplicates.forEach(indexed::remove)
            indexed
        }
    }
    private val seasons = LruCache<String, CachedSeason>(6)
    private val noMatches = LruCache<String, NoMatch>(80)
    private val images = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private data class AliasScope(val kind: TmdbCatalog.Kind, val local: String)
    private val aliases = LruCache<AliasScope, String>(96)
    private data class LookupKey(val scope: String, val target: TmdbCatalog.Target, val use: TmdbImageUse)
    private data class Lookup(val film: Film, val key: String, val generation: Int)
    private val pending = TmdbRequests<LookupKey, Lookup, Response<Metadata>>()
    private val scopedMemory = object : LruCache<LookupKey, Memory>(12 * 1024 * 1024) {
        override fun sizeOf(key: LookupKey, value: Memory): Int = with(value.response.value) {
            (this?.poster?.allocationByteCount ?: 0) + (this?.backdrop?.allocationByteCount ?: 0) + 12_000
        }
    }
    private val mutableRevision = MutableStateFlow(0)
    val revision = mutableRevision.asStateFlow()
    @Volatile private var generation = 0
    @Volatile private var blockedUntil = 0L

    fun invalidate() {
        generation++
        blockedUntil = 0L
        pending.clear()
        scopedMemory.evictAll()
        images.evictAll()
        noMatches.evictAll()
        seasons.evictAll()
        mutableRevision.value = generation
    }

    fun test(key: String, done: (Response<Boolean>) -> Unit) = submit(done) {
        val data = json("authentication", key)
        if (data.optBoolean("success")) Response(true, "This key works.")
        else Response(note = "TMDB did not accept this key.")
    }

    private fun kind(film: Film) = if (film.episode) TmdbCatalog.Kind.Tv else TmdbCatalog.Kind.Movie
    private fun alias(film: Film, kind: TmdbCatalog.Kind): String {
        val scope = AliasScope(kind, film.identity.matchScope)
        return aliases.get(scope) ?: TmdbRefreshPolicy.aliasKey(kind, scope.local).also { aliases.put(scope, it) }
    }

    /** Consumer can unregister without canceling shared lookups owned by another screen. */
    fun find(film: Film, key: String, done: (Response<Metadata>) -> Unit): () -> Unit {
        val kind = kind(film)
        val episode = TmdbQuery.episodeFromFilm(film)
        if (kind == TmdbCatalog.Kind.Tv && episode == null) {
            done(Response(note = "No unambiguous local season and episode number. The video can still be played."))
            return {}
        }
        return findTarget(film, TmdbCatalog.Target(kind, episode?.season, episode?.number), key, done)
    }

    fun findEpisodePreview(film: Film, key: String, done: (Response<Metadata>) -> Unit): () -> Unit =
        findEpisodePreview(film, key, TmdbImageUse.EpisodePreview, done)

    fun findCompactEpisodePreview(film: Film, key: String, done: (Response<Metadata>) -> Unit): () -> Unit =
        findEpisodePreview(film, key, TmdbImageUse.CompactEpisode, done)

    private fun findEpisodePreview(
        film: Film, key: String, use: TmdbImageUse, done: (Response<Metadata>) -> Unit,
    ): () -> Unit {
        val episode = TmdbQuery.episodeFromFilm(film) ?: return find(film, key, done)
        return findTarget(film, TmdbCatalog.Target(TmdbCatalog.Kind.Tv, episode.season, episode.number),
            key, done, use)
    }

    fun findSeries(film: Film, key: String, done: (Response<Metadata>) -> Unit): () -> Unit =
        findTarget(film, TmdbCatalog.Target(TmdbCatalog.Kind.Tv), key, done)

    fun findSeason(film: Film, season: Int, key: String, done: (Response<Metadata>) -> Unit): () -> Unit =
        findTarget(film, TmdbCatalog.Target(TmdbCatalog.Kind.Tv, season), key, done)

    fun findMovieCard(film: Film, key: String, wide: Boolean, done: (Response<Metadata>) -> Unit): () -> Unit =
        findTarget(film, TmdbCatalog.Target(TmdbCatalog.Kind.Movie), key, done,
            if (wide) TmdbImageUse.Banner else TmdbImageUse.Poster)

    fun findSeriesCard(film: Film, key: String, wide: Boolean, done: (Response<Metadata>) -> Unit): () -> Unit =
        findTarget(film, TmdbCatalog.Target(TmdbCatalog.Kind.Tv), key, done,
            if (wide) TmdbImageUse.Banner else TmdbImageUse.Poster)

    fun manualCandidates(film: Film, search: String, key: String, done: (Response<List<ManualCandidate>>) -> Unit) {
        val query = search.trim().take(160)
        if (query.isEmpty()) {
            done(Response(note = "Enter a title to search."))
            return
        }
        val requestGeneration = generation
        submit<List<ManualCandidate>>({ result -> if (generation == requestGeneration) done(result) }) {
            val now = System.currentTimeMillis()
            if (now < blockedUntil) return@submit Response(note = "TMDB lookups are paused. Try again later.")
            try {
                val results = candidates(kind(film), TmdbQuery.Title(query, null), key).take(8)
                Response(results.map { ManualCandidate(it, image(it.posterPath, "w185")) })
            } catch (error: HttpFailure) {
                backoff(error, now, requestGeneration)
                throw error
            }
        }
    }

    fun setManualMatch(film: Film, id: Int?, done: (Response<Boolean>) -> Unit) {
        submit<Boolean>({ result ->
            if (result.value == true) invalidate()
            done(result)
        }) {
            try {
                manual.set(alias(film, kind(film)), id)
                Response(true)
            } catch (_: Exception) {
                Response(note = "Couldn’t save the match on this device.")
            }
        }
    }

    private fun findTarget(
        film: Film, target: TmdbCatalog.Target, key: String, done: (Response<Metadata>) -> Unit,
        use: TmdbImageUse = TmdbImageUse.Full,
    ): () -> Unit {
        if (work.isShutdown) return {}
        val request = LookupKey(film.identity.matchScope, target, use)
        val now = System.currentTimeMillis()
        scopedMemory.get(request)?.takeIf { now < it.retryAt }?.let { done(it.response); return {} }
        if (use != TmdbImageUse.Full) {
            scopedMemory.get(request.copy(use = TmdbImageUse.Full))
                ?.takeIf { now < it.retryAt && it.response.value != null }?.let { full ->
                    val value = checkNotNull(full.response.value)
                    val (poster, backdrop) = use.images({ value.poster }, { value.backdrop })
                    done(full.response.copy(value = value.copy(poster = poster, backdrop = backdrop)))
                    return {}
                }
        }
        val priority = if (use == TmdbImageUse.Full) TmdbRequests.Priority.Detail else TmdbRequests.Priority.Card
        val cancel = pending.subscribe(request, Lookup(film, key, generation), priority, done)
        pumpLookups()
        return cancel
    }

    private fun pumpLookups() {
        if (work.isShutdown) return
        val job = pending.next() ?: return
        val request = job.key
        val (film, key, requested) = job.input
        try {
            work.execute {
                fun wanted() = job.wanted && requested == generation && !Thread.currentThread().isInterrupted
                val value = try {
                    if (!wanted()) null else load(alias(film, request.target.kind), film,
                        request.target, key, requested, request.use, ::wanted)
                } catch (_: Abandoned) {
                    null
                } catch (_: Exception) {
                    Memory(Response(note = "Couldn’t reach TMDB. Local playback still works."),
                        System.currentTimeMillis() + TmdbRefreshPolicy.RETRY_MS)
                }
                main.post {
                    if (!work.isShutdown) {
                        val valid = value?.takeIf { requested == generation }
                        if (valid != null && job.wanted) scopedMemory.put(request, valid)
                        try { pending.finish(job, valid?.response) } finally { pumpLookups() }
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Manual requests share the bounded executor; their completion restarts the pump.
            pending.finish(job, null)
        }
    }

    private fun load(
        scope: String, film: Film, target: TmdbCatalog.Target, key: String, requested: Int,
        use: TmdbImageUse, wanted: () -> Boolean,
    ): Memory {
        fun requireWanted() { if (!wanted()) throw Abandoned() }
        requireWanted()
        val now = System.currentTimeMillis()
        val manualId = runCatching { manual.read(scope) }.getOrNull()
        val oldMatch = if (manualId == null) disk.readMatch(scope) else null
        var id = manualId ?: oldMatch?.tmdbId
        fun savedEntry(remoteId: Int): TmdbDiskCache.Entry? {
            val base = target.cacheKey(remoteId)
            if (use == TmdbImageUse.Full) return disk.read(base)
            val exact = disk.read(base + use.suffix, use)
            if (exact?.let { TmdbRefreshPolicy.fresh(it.fetched, now) } == true) return exact
            val general = if (use == TmdbImageUse.CompactEpisode)
                disk.read(base + TmdbImageUse.EpisodePreview.suffix, use) else null
            if (general?.let { TmdbRefreshPolicy.fresh(it.fetched, now) } == true) return general
            val full = disk.read(base, use)
            return listOfNotNull(exact, general, full).maxByOrNull { it.fetched }
        }
        var saved = id?.let(::savedEntry)
        fun result(value: Metadata?, note: String?, next: Long) =
            Memory(Response(value, note, manualId != null), next)
        requireWanted()
        val freshMatch = manualId != null || oldMatch?.let { TmdbRefreshPolicy.fresh(it.fetched, now) } == true
        if (freshMatch && saved != null && TmdbRefreshPolicy.fresh(saved.fetched, now)) {
            val expiry = minOf(
                saved.fetched + TmdbRefreshPolicy.FRESH_MS,
                oldMatch?.fetched?.plus(TmdbRefreshPolicy.FRESH_MS) ?: Long.MAX_VALUE,
            )
            return result(saved.value, null, expiry)
        }
        if (now < blockedUntil) return result(saved?.value, "TMDB lookups are paused. Try again later.", blockedUntil)
        if (key.isBlank()) return result(saved?.value, "Set a TMDB key in Settings to retrieve metadata.", now)
        return try {
            if (!freshMatch) {
                val query = TmdbQuery.fromFilm(film)
                if (query.text.isBlank()) {
                    return result(null, "The series name is unavailable. Use Fix match to identify it.", now + TmdbRefreshPolicy.RETRY_MS)
                }
                noMatches.get(scope)?.takeIf { now - it.at in 0 until TmdbRefreshPolicy.RETRY_MS }?.let {
                    return result(null, it.note, it.at + TmdbRefreshPolicy.RETRY_MS)
                }
                // A remake may have the same name; one episode's season is not
                // enough to choose an identity for all its local seasons.
                requireWanted()
                val exact = TmdbCatalog.exact(query, candidates(target.kind, query, key))
                requireWanted()
                val match = exact.singleOrNull()
                    ?: throw Unresolved(if (exact.isEmpty()) "No exact TMDB match. Your local video is unchanged."
                    else "Multiple TMDB matches. Use Fix match to choose.")
                id = match.id
                if (requested == generation) disk.writeMatch(scope, TmdbDiskCache.Match(match.id, now))
                saved = savedEntry(match.id)
                if (saved?.let { TmdbRefreshPolicy.fresh(it.fetched, now) } == true) {
                    return result(saved?.value, null, now + TmdbRefreshPolicy.FRESH_MS)
                }
            }
            val resolvedId = checkNotNull(id)
            requireWanted()
            val metadata = details(target, resolvedId, key, use, requested, ::requireWanted)
            requireWanted()
            val detailKey = target.cacheKey(resolvedId) + use.suffix
            if (requested == generation) disk.write(detailKey, metadata, now)
            result(metadata, null, now + TmdbRefreshPolicy.FRESH_MS)
        } catch (error: Abandoned) {
            throw error
        } catch (error: Unresolved) {
            if (requested == generation && id == oldMatch?.tmdbId && !freshMatch) {
                noMatches.put(scope, NoMatch(error.messageForUser, now))
            }
            result(null, error.messageForUser, now + TmdbRefreshPolicy.RETRY_MS)
        } catch (error: HttpFailure) {
            backoff(error, now, requested)
            // Only retain stale data for transient connectivity/service errors. A
            // removed or invalid resource must not appear as a new successful match.
            result(saved?.value?.takeIf { error.status != 404 }, when (error.status) {
                401, 403 -> "TMDB rejected this key. Check Settings."
                404 -> "TMDB couldn’t find this series, season, or episode."
                429 -> "TMDB is busy. Try again in a little while."
                else -> "TMDB couldn’t refresh this title right now."
            }, maxOf(blockedUntil, now + TmdbRefreshPolicy.RETRY_MS))
        } catch (_: Exception) {
            result(saved?.value, "Couldn’t reach TMDB. Local playback still works.", now + TmdbRefreshPolicy.RETRY_MS)
        }
    }

    private fun backoff(error: HttpFailure, now: Long, requested: Int) {
        if (requested == generation && error.status in setOf(401, 403, 429)) {
            blockedUntil = now + error.retryMs
        }
    }

    private fun candidates(kind: TmdbCatalog.Kind, query: TmdbQuery.Title, key: String): List<TmdbCatalog.Candidate> {
        val tv = kind == TmdbCatalog.Kind.Tv
        val name = if (tv) "name" else "title"
        val original = if (tv) "original_name" else "original_title"
        val date = if (tv) "first_air_date" else "release_date"
        return json(TmdbCatalog.searchPath(kind, query, ::encode), key).optJSONArray("results").objects()
            .mapNotNull { item ->
                val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
                val title = item.string(name).ifBlank { item.string(original) }.take(180)
                    .takeIf(String::isNotBlank) ?: return@mapNotNull null
                TmdbCatalog.Candidate(id, title, item.string(original).take(180),
                    item.string(date).take(4).toIntOrNull(), item.string("poster_path"))
            }.distinctBy(TmdbCatalog.Candidate::id).toList()
    }

    private fun seasonPayload(id: Int, season: Int, key: String, requested: Int): CachedSeason {
        val target = TmdbCatalog.Target(TmdbCatalog.Kind.Tv, season)
        val path = target.path(id)
        val now = System.currentTimeMillis()
        seasons.get(path)?.takeIf { TmdbRefreshPolicy.fresh(it.at, now) }?.let { return it }
        val data = json("$path?language=en-US", key)
        if (!target.matches(id, data.optInt("id"), data.optInt("season_number", -1), -1)) {
            throw Unresolved("TMDB returned a different season. No metadata was applied.")
        }
        return CachedSeason(data, now).also { if (requested == generation) seasons.put(path, it) }
    }

    private fun details(
        target: TmdbCatalog.Target, id: Int, key: String, use: TmdbImageUse, requested: Int,
        requireWanted: () -> Unit,
    ): Metadata {
        val season = target.season
        val detailQuery = use.detailQuery
        val data = when {
            season != null && target.episode == null -> seasonPayload(id, season, key, requested).payload
            season != null && use.fromSeason -> {
                // A season response has the episode title, overview, score, date,
                // runtime and still. Reuse it for rows; Details requests its own IMDb ID.
                seasonPayload(id, season, key, requested).episodes[target.episode]
                    ?: run { requireWanted(); json("${target.path(id)}$detailQuery", key) }
            }
            else -> json("${target.path(id)}$detailQuery", key)
        }
        val visibleShowId = data.optInt("show_id")
        if ((visibleShowId > 0 && visibleShowId != id) ||
            !target.matches(id, data.optInt("id"), data.optInt("season_number", -1), data.optInt("episode_number", -1))) {
            throw Unresolved("TMDB returned a different title, season, or episode. No metadata was applied.")
        }
        val movie = target.kind == TmdbCatalog.Kind.Movie
        val date = data.string(when {
            movie -> "release_date"
            target.season == null -> "first_air_date"
            else -> "air_date"
        })
        fun loadPoster(): Bitmap? {
            requireWanted()
            return if (target.episode == null) image(data.string("poster_path"), "w342") else null
        }
        fun loadBackdrop(): Bitmap? {
            requireWanted()
            return when {
                target.episode != null -> image(data.string("still_path"), if (use == TmdbImageUse.CompactEpisode) "w300" else "w780")
                target.season == null -> image(data.string("backdrop_path"), "w780")
                else -> null
            }
        }
        val (poster, backdrop) = use.images(::loadPoster, ::loadBackdrop)
        val imdb = TmdbQuery.imdbId(data.optJSONObject("external_ids")?.string("imdb_id").orEmpty())
            ?: if (movie) TmdbQuery.imdbId(data.string("imdb_id")) else null
        val credits = data.optJSONObject("credits")
        val cast = (credits?.optJSONArray("cast").objects() + credits?.optJSONArray("guest_stars").objects() +
            data.optJSONArray("guest_stars").objects()).mapNotNull { person ->
                person.string("name").take(100).takeIf(String::isNotEmpty)?.let { name ->
                    CastCredit(name, person.string("character").take(120).takeIf(String::isNotEmpty))
                }
            }.distinctBy(CastCredit::name).take(8).toList()
        return Metadata(
            data.string(if (movie) "title" else "name").take(180), date.take(4),
            TmdbQuery.rating(data.optDouble("vote_average"), data.optInt("vote_count")), data.string("overview").take(2500),
            poster, imdb, backdrop, genres(data), data.optInt("runtime").takeIf { it in 1..1440 }, cast, date.take(10),
        )
    }

    private fun JSONObject.string(field: String): String =
        if (isNull(field)) "" else optString(field).trim()

    private fun JSONArray?.objects(): Sequence<JSONObject> =
        if (this == null) emptySequence() else (0 until minOf(length(), 60)).asSequence().mapNotNull { optJSONObject(it) }

    private fun genres(data: JSONObject): List<String> = data.optJSONArray("genres").objects()
        .map { it.string("name").take(60) }.filter(String::isNotEmpty).distinct().take(5).toList()

    private fun image(path: String, size: String): Bitmap? {
        if (!validImagePath.matches(path)) return null
        val imageKey = "$size:$path"
        images.get(imageKey)?.let { return it }
        return runCatching {
            val payload = bytes("https://image.tmdb.org/t/p/$size$path", null, 2_000_000, 3_500)
            val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(payload, 0, payload.size, dimensions)
            if (dimensions.outWidth <= 0 || dimensions.outHeight <= 0 ||
                dimensions.outWidth > 8_192 || dimensions.outHeight > 8_192) return null
            var sample = 1
            while ((dimensions.outWidth / sample).toLong() * (dimensions.outHeight / sample) > 786_432L) sample *= 2
            BitmapFactory.decodeByteArray(payload, 0, payload.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()?.also { images.put(imageKey, it) }
    }

    private fun json(path: String, key: String): JSONObject {
        val jwt = TmdbQuery.isBearer(key)
        val separator = if ('?' in path) "&" else "?"
        val suffix = if (jwt) "" else "${separator}api_key=${encode(key)}"
        return JSONObject(String(bytes("https://api.themoviedb.org/3/$path$suffix", key.takeIf { jwt }, 1_000_000), Charsets.UTF_8))
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun bytes(url: String, bearer: String?, max: Int, timeoutMs: Int = 7_000): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = minOf(6_000, timeoutMs)
            connection.readTimeout = timeoutMs
            bearer?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            val status = connection.responseCode
            if (status !in 200..299) throw HttpFailure(status, TmdbRefreshPolicy.retryDelay(connection.getHeaderField("Retry-After"), System.currentTimeMillis()))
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
                main.post {
                    if (!work.isShutdown) {
                        try { done(response) } finally { pumpLookups() }
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            done(Response(note = "Please wait for the current TMDB request to finish."))
        }
    }

    fun close() {
        pending.clear()
        work.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }
}
