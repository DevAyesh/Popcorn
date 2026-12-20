package io.github.devayesh.popcorn

import java.net.URI

internal enum class ShowcaseCategory(val width: Int, val height: Int) {
    Poster(400, 600), Preview(256, 384)
}

internal data class ShowcaseAsset(
    val id: String,
    val title: String,
    val category: ShowcaseCategory,
    val filename: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Int,
    val remoteUrl: String?,
    val localPath: String?,
)

internal object ShowcaseArtworkRules {
    private val identity = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val privateHost = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.ufs\\.sh")
    private val fileKey = Regex("/f/[A-Za-z0-9_-]{1,256}")
    const val MaxBytes = 256 * 1024

    fun trustedUrl(value: String?, host: String?): URI? {
        if (value.isNullOrBlank() || host == null || !privateHost.matches(host) || value.length > 400) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        return uri.takeIf {
            it.scheme == "https" && it.rawAuthority == host && it.host == host &&
                it.rawQuery == null && it.rawFragment == null && fileKey.matches(it.rawPath.orEmpty())
        }
    }

    fun validAsset(asset: ShowcaseAsset): Boolean {
        val filename = "${asset.id}-${asset.category.name.lowercase(java.util.Locale.ROOT)}.webp"
        return asset.id.length in 1..80 && identity.matches(asset.id) &&
            asset.title.isNotBlank() && asset.title.length <= 100 && asset.title.none(Char::isISOControl) &&
            asset.filename == filename && asset.width == asset.category.width && asset.height == asset.category.height &&
            asset.sizeBytes in 1..MaxBytes && when (asset.category) {
                ShowcaseCategory.Poster -> asset.localPath == null
                ShowcaseCategory.Preview -> asset.remoteUrl == null && asset.localPath == "onboarding/$filename"
            }
    }

    fun index(assets: List<ShowcaseAsset>): Map<Pair<String, ShowcaseCategory>, ShowcaseAsset> {
        require(assets.size <= 64 && assets.all(::validAsset))
        return assets.associateBy { it.id to it.category }.also { index ->
            require(index.size == assets.size)
            require(assets.filter { it.category == ShowcaseCategory.Preview }.all { preview ->
                index[preview.id to ShowcaseCategory.Poster]?.title == preview.title
            })
        }
    }

    private val orderedIds = listOf(
        "interstellar", "arcane", "game-of-thrones", "spider-man-across-the-spider-verse",
        "breaking-bad", "attack-on-titan", "the-odyssey",
    )

    fun orderedPreviews(index: Map<Pair<String, ShowcaseCategory>, ShowcaseAsset>): List<ShowcaseAsset> {
        return index.values.filter { it.category == ShowcaseCategory.Preview }.sortedWith(
            compareBy<ShowcaseAsset> { orderedIds.indexOf(it.id).takeIf { position -> position >= 0 } ?: Int.MAX_VALUE }
                .thenBy { it.id },
        )
    }

    // Disjoint column groups prevent duplicates across columns even when the
    // strips travel at different speeds. Six slots per strip loop both the
    // two-item and the three-item groups without repeating at the seam.
    fun <T> columns(items: List<T>): List<List<T>> {
        require(items.size == 7 && items.distinct().size == items.size)
        return listOf(items.subList(0, 2), items.subList(2, 4), items.subList(4, 7))
    }
}
