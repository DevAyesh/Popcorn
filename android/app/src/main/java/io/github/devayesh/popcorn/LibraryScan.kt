package io.github.devayesh.popcorn

/** Provider-agnostic, bounded traversal. Android only supplies rows and constructs URIs. */
internal object LibraryScan {
    data class Document(
        val id: String,
        val name: String,
        val mime: String?,
        val modified: Long,
        val directory: Boolean,
        val sizeBytes: Long? = null,
    )
    data class Found(val document: Document, val location: MediaLocation)
    data class Result(val media: List<Found>, val truncated: Boolean, val inaccessibleFolders: Int)
    private data class Pending(val folder: MediaFolder, val parents: List<MediaFolder>)

    fun walk(
        identity: String,
        root: MediaFolder,
        limit: Int = 10_000,
        cancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
        visitChildren: (id: String, consume: (Document) -> Boolean) -> Boolean,
    ): Result {
        val pending = ArrayDeque<Pending>().apply { add(Pending(root, emptyList())) }
        // Register aliases when enqueued, so repeated provider rows never grow the
        // pending queue. The first breadth-first canonical path still wins.
        val scheduledFolders = mutableSetOf(root.id)
        val foundIds = mutableSetOf<String>()
        val media = mutableListOf<Found>()
        var entries = 0
        var inaccessible = 0
        var truncated = false
        while (pending.isNotEmpty() && !truncated) {
            if (cancelled()) throw InterruptedException("Library scan canceled")
            val (folder, parents) = pending.removeFirst()
            val location = MediaLocation(identity, parents + folder)
            val available = visitChildren(folder.id) { entry ->
                if (cancelled()) throw InterruptedException("Library scan canceled")
                if (++entries > limit) {
                    truncated = true
                    false
                } else {
                    if (entry.directory) {
                        if (scheduledFolders.add(entry.id)) {
                            pending.addLast(Pending(MediaFolder(entry.id, entry.name), location.folders))
                        }
                    } else if (LibraryRules.isVideo(entry.name, entry.mime) && foundIds.add(entry.id)) {
                        media += Found(entry, location)
                    }
                    true
                }
            }
            if (!available) {
                if (folder.id == root.id) error("Selected folder is unavailable")
                inaccessible++
            }
        }
        // Alias rows for the same provider document represent one playable URI.
        // Separate copies have different IDs and remain separate local items.
        return Result(media, truncated, inaccessible)
    }
}
