package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Bounded, disposable offline cache. No credentials or local paths are written here. */
internal class TmdbDiskCache(private val directory: File) {
    data class Entry(val value: TmdbClient.Metadata, val fetched: Long)

    private fun prefix(id: String) = "m-${TmdbRefreshPolicy.digest(id)}"

    data class Match(val tmdbId: Int, val fetched: Long)

    private var writesUntilPrune = 1
    private val recentMatches = LruCache<String, Match>(96)

    fun readMatch(id: String): Match? {
        recentMatches.get(id)?.let { return it }
        return runCatching {
            val file = File(directory, "a-${TmdbRefreshPolicy.digest(id)}.json")
            val data = JSONObject(file.readText())
            val tmdbId = data.optInt("tmdbId")
            if (data.optString("id") != id || tmdbId <= 0) null
            else Match(tmdbId, data.getLong("at")).also { recentMatches.put(id, it) }
        }.getOrNull()
    }

    fun writeMatch(id: String, match: Match) = runCatching {
        directory.mkdirs()
        val file = AtomicFile(File(directory, "a-${TmdbRefreshPolicy.digest(id)}.json"))
        val stream = file.startWrite()
        try {
            stream.write(JSONObject().put("id", id).put("tmdbId", match.tmdbId)
                .put("at", match.fetched).toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        recentMatches.put(id, match)
        maybePrune()
    }.getOrNull()

    private fun maybePrune() {
        if (--writesUntilPrune > 0) return
        // One scan on startup, then one per batch. The serialized writer permits
        // at most seven extra entries between sweeps.
        writesUntilPrune = 8
        val entries = directory.listFiles().orEmpty()
            .filter { it.extension == "json" && (it.name.startsWith("m-") || it.name.startsWith("a-")) }
            .map { it to it.lastModified() }
            .groupBy { (file, _) -> file.name.first() }
        for ((prefix, group) in entries) {
            for ((file, _) in group.sortedByDescending { (_, modified) -> modified }.drop(TmdbRefreshPolicy.MAX_DISK_ENTRIES)) {
                file.delete()
                if (prefix == 'm') {
                    File(directory, file.nameWithoutExtension + ".jpg").delete()
                    File(directory, file.nameWithoutExtension + ".backdrop.jpg").delete()
                }
            }
        }
    }

    fun read(id: String, use: TmdbImageUse = TmdbImageUse.Full): Entry? = runCatching {
        val name = prefix(id)
        val file = File(directory, "$name.json")
        if (!file.isFile) return null
        val data = JSONObject(file.readText())
        if (data.optString("id") != id) return null
        fun decodePoster() = if (data.optBoolean("hasPoster")) BitmapFactory.decodeFile(File(directory, "$name.jpg").path) else null
        fun decodeBackdrop(): Bitmap? {
            if (!data.optBoolean("hasBackdrop")) return null
            val path = File(directory, "$name.backdrop.jpg").path
            if (use != TmdbImageUse.CompactEpisode) return BitmapFactory.decodeFile(path)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 300) sample *= 2
            return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        val (poster, backdrop) = use.images(::decodePoster, ::decodeBackdrop)
        val genres = data.optJSONArray("genres")?.let { names ->
            (0 until minOf(names.length(), 5)).mapNotNull { i ->
                names.optString(i).take(60).takeIf { !names.isNull(i) && it.isNotBlank() }
            }
        }.orEmpty()
        val cast = data.optJSONArray("cast")?.let { words ->
            (0 until minOf(words.length(), 8)).mapNotNull { i ->
                val credit = words.optJSONObject(i) ?: return@mapNotNull null
                val creditName = credit.optString("name").take(100).takeIf {
                    !credit.isNull("name") && it.isNotBlank()
                } ?: return@mapNotNull null
                val role = credit.optString("character").take(120).takeIf {
                    !credit.isNull("character") && it.isNotBlank()
                }
                TmdbClient.CastCredit(creditName, role)
            }
        }.orEmpty()
        Entry(
            TmdbClient.Metadata(
                data.getString("title"), data.getString("year"),
                data.optDouble("rating").takeIf { it in 0.0..10.0 },
                data.getString("description"), poster, TmdbQuery.imdbId(data.optString("imdbId")),
                backdrop, genres, data.optInt("runtimeMinutes").takeIf { it in 1..1440 }, cast,
                airDate = data.optString("airDate").takeUnless { it == "null" }.orEmpty()
            ),
            data.getLong("at")
        )
    }.getOrNull()

    fun write(id: String, item: TmdbClient.Metadata, now: Long) {
        runCatching {
            directory.mkdirs()
            val name = prefix(id)
            val hasPoster = writeImage("$name.jpg", item.poster)
            val hasBackdrop = writeImage("$name.backdrop.jpg", item.backdrop)
            val cast = JSONArray().apply {
                item.cast.forEach { credit ->
                    put(JSONObject().put("name", credit.name).put("character", credit.character))
                }
            }
            val data = JSONObject().put("id", id).put("at", now).put("title", item.title)
                .put("year", item.year).put("rating", item.rating).put("description", item.description)
                .put("imdbId", item.imdbId).put("genres", JSONArray(item.genres))
                .put("cast", cast).put("runtimeMinutes", item.runtimeMinutes).put("airDate", item.airDate)
                .put("hasPoster", hasPoster).put("hasBackdrop", hasBackdrop)
            val metadata = AtomicFile(File(directory, "$name.json"))
            val stream = metadata.startWrite()
            try {
                stream.write(data.toString().toByteArray(Charsets.UTF_8))
                metadata.finishWrite(stream)
            } catch (_: Exception) {
                metadata.failWrite(stream)
            }
            maybePrune()
        }
    }

    private fun writeImage(fileName: String, bitmap: Bitmap?): Boolean {
        val file = File(directory, fileName)
        if (bitmap == null) {
            file.delete()
            return false
        }
        val atomic = AtomicFile(file)
        return runCatching {
            val stream = atomic.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream))
                atomic.finishWrite(stream)
                true
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
        }.getOrDefault(false)
    }
}
