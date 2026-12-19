package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Bounded, disposable offline cache. No credentials or local paths are written here. */
internal class TmdbDiskCache(private val directory: File) {
    data class Entry(val value: TmdbClient.Metadata, val fetched: Long)

    private fun prefix(id: String) = "m-${id.hashCode().toUInt().toString(16)}"

    fun read(id: String): Entry? = runCatching {
        val name = prefix(id)
        val file = File(directory, "$name.json")
        if (!file.isFile) return null
        val data = JSONObject(file.readText())
        if (data.optString("id") != id) return null
        val poster = if (data.optBoolean("hasPoster")) BitmapFactory.decodeFile(File(directory, "$name.jpg").path)
            else null
        val backdrop = if (data.optBoolean("hasBackdrop")) BitmapFactory.decodeFile(
            File(directory, "$name.backdrop.jpg").path
        ) else null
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
                backdrop, genres, data.optInt("runtimeMinutes").takeIf { it in 1..1440 }, cast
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
                .put("cast", cast).put("runtimeMinutes", item.runtimeMinutes)
                .put("hasPoster", hasPoster).put("hasBackdrop", hasBackdrop)
            val metadata = AtomicFile(File(directory, "$name.json"))
            val stream = metadata.startWrite()
            try {
                stream.write(data.toString().toByteArray(Charsets.UTF_8))
                metadata.finishWrite(stream)
            } catch (_: Exception) {
                metadata.failWrite(stream)
            }
            val extra = directory.listFiles().orEmpty().filter { it.extension == "json" }
                .sortedByDescending(File::lastModified).drop(TmdbRefreshPolicy.MAX_DISK_ENTRIES)
            for (file in extra) {
                file.delete()
                File(directory, file.nameWithoutExtension + ".jpg").delete()
                File(directory, file.nameWithoutExtension + ".backdrop.jpg").delete()
            }
        }
    }

    private fun writeImage(fileName: String, bitmap: Bitmap?): Boolean {
        val file = File(directory, fileName)
        if (bitmap == null) {
            file.delete()
            return false
        }
        return runCatching {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }.getOrDefault(false)
    }
}
