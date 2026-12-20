package io.github.devayesh.popcorn

import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

/** Stored separately from disposable artwork/metadata caches. Scope keys are local digests. */
internal class TmdbManualMatches(private val backing: File) {
    fun read(scope: String): Int? = matches().optInt(scope).takeIf { it > 0 }

    fun set(scope: String, id: Int?) {
        require(id == null || id > 0)
        backing.parentFile?.mkdirs()
        val data = matches()
        if (id == null) data.remove(scope) else data.put(scope, id)
        val file = AtomicFile(backing)
        val stream = file.startWrite()
        try {
            stream.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun matches(): JSONObject {
        val file = AtomicFile(backing)
        if (!backing.exists() && !File(backing.path + ".bak").exists()) return JSONObject()
        // Do not overwrite previous choices if a real storage/parsing error occurs.
        return file.openRead().use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
    }
}
