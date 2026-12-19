package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

/** Bounded, disposable offline cache. No credentials or local paths are written here. */
internal class TmdbDiskCache(private val directory: File) {
    data class Entry(val value: TmdbClient.Metadata, val fetched: Long)

    private fun prefix(id: String) = "m-${id.hashCode().toUInt().toString(16)}"

    fun read(id: String): Entry? = runCatching {
        val file = File(directory, prefix(id) + ".json")
        if (!file.isFile) return null
        val data = JSONObject(file.readText())
        if (data.optString("id") != id) return null
        val poster = if (data.optBoolean("hasPoster")) BitmapFactory.decodeFile(
            File(directory, prefix(id) + ".jpg").path
        ) else null
        Entry(TmdbClient.Metadata(data.getString("title"), data.getString("year"), data.optDouble("rating").takeIf { it in 0.0..10.0 },
            data.getString("description"), poster, TmdbQuery.imdbId(data.optString("imdbId"))), data.getLong("at"))
    }.getOrNull()

    fun write(id: String, item: TmdbClient.Metadata, now: Long) {
        runCatching {
            directory.mkdirs()
            val name = prefix(id)
            val poster = File(directory, "$name.jpg")
            val old = File(directory, "$name.json")
            old.delete()
            val hasImage = item.poster?.let { bitmap ->
                poster.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it) }
            } ?: false
            if (!hasImage) poster.delete()
            old.writeText(JSONObject().put("id", id).put("at", now).put("title", item.title)
                .put("year", item.year).put("rating", item.rating).put("description", item.description)
                .put("imdbId", item.imdbId)
                .put("hasPoster", hasImage).toString())
            val extra = directory.listFiles().orEmpty().filter { it.extension == "json" }
                .sortedByDescending(File::lastModified).drop(TmdbRefreshPolicy.MAX_DISK_ENTRIES)
            for (file in extra) {
                file.delete()
                File(directory, file.nameWithoutExtension + ".jpg").delete()
            }
        }
    }
}
