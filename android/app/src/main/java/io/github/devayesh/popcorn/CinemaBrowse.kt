package io.github.devayesh.popcorn

import android.view.View
import android.widget.ImageView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

/** Bridge the already bounded, main-thread callback catalog to a visible composable's lifecycle. */
@Composable
internal fun rememberCinemaMetadata(
    film: Film, tmdb: TmdbClient, savedKey: String?, series: Boolean = false,
): TmdbClient.Metadata? {
    val revision by tmdb.revision.collectAsStateWithLifecycle()
    var result by remember(film.uri, film.identity, tmdb, savedKey, series, revision) {
        mutableStateOf<TmdbClient.Metadata?>(null)
    }
    DisposableEffect(film.uri, film.identity, tmdb, savedKey, series, revision) {
        val receive: (TmdbClient.Response<TmdbClient.Metadata>) -> Unit = { result = it.value }
        val cancel = when {
            savedKey == null -> null
            series -> tmdb.findSeries(film, savedKey, receive)
            film.episode -> tmdb.findEpisodePreview(film, savedKey, receive)
            else -> tmdb.find(film, savedKey, receive)
        }
        onDispose { cancel?.invoke() }
    }
    return result
}

@Composable
internal fun CinemaArtwork(
    film: Film,
    wide: Boolean,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    modifier: Modifier = Modifier,
) {
    CinemaArtworkContent(film, wide, artwork, rememberCinemaMetadata(film, tmdb, savedKey), modifier)
}

@Composable
internal fun CinemaArtworkContent(
    film: Film,
    wide: Boolean,
    artwork: VideoArtwork,
    metadata: TmdbClient.Metadata?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val mix = remember(film.name) { .035f * ((film.name.hashCode() and 3) + 1) }
    val fallback = lerp(colors.surfaceVariant, colors.primary, mix)
    val remote = if (wide) metadata?.backdrop ?: metadata?.poster else metadata?.poster ?: metadata?.backdrop
    val image = remember(remote) { remote?.asImageBitmap() }
    key(film.uri) {
        Box(
            modifier.clip(RoundedCornerShape(if (wide) 14.dp else 10.dp)).background(fallback),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (film.episode) R.drawable.nav_shows else R.drawable.nav_movies),
                contentDescription = null,
                modifier = Modifier.size(if (wide) 30.dp else 24.dp),
                tint = colors.onSurfaceVariant.copy(alpha = .48f),
            )
            // A distinct AndroidView identity prevents a prior clip's decoded frame from being reused.
            // Remote art is layered above the local preview; a late local decode cannot overwrite it.
            val needsLocalPreview = remember { remote == null }
            if (needsLocalPreview) AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        artwork.bind(this, film.uri)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Crossfade(
                targetState = image,
                animationSpec = tween<Float>(200),
                modifier = Modifier.fillMaxSize(),
                label = "Artwork",
            ) { target ->
                if (target != null) Image(
                    bitmap = target,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

internal enum class CinemaSort(val caption: String) {
    TITLE_ASC("Title A–Z"),
    TITLE_DESC("Title Z–A"),
    MODIFIED("Recently modified"),
}

private data class BrowseTile(val film: Film, val series: String? = null, val episodes: List<Film> = emptyList()) {
    val title get() = series ?: film.title
    val key get() = if (series == null) "media:${film.uri}" else "series:${film.localGroupKey ?: film.uri}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemaBrowse(
    items: List<Film>,
    movieOnly: Boolean?,
    query: String,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    resumeAt: (Film) -> Long,
    durationOf: (Film) -> Long,
    isWatched: (Film) -> Boolean,
    onDetails: (Film, String?, List<Film>) -> Unit,
    state: LazyGridState = rememberLazyGridState(),
    showHeading: Boolean = true,
) {
    var sort by rememberSaveable(movieOnly) { mutableStateOf(CinemaSort.TITLE_ASC) }
    var showSort by remember { mutableStateOf(false) }
    val term = query.trim()
    val groups = remember(items, movieOnly) {
        if (movieOnly == true) null else LibraryRules.groupResolvedEpisodes(items.filter(Film::episode))
    }
    val sections = remember(items, groups, term, movieOnly, sort) {
        val movieTiles = items.filter { !it.episode && it.matchesLibraryQuery(term) }.map { BrowseTile(it) }
        val seriesTiles = groups?.series.orEmpty().mapNotNull { series ->
            val episodes = series.seasons.flatMap { it.episodes }
            episodes.firstOrNull()?.let { BrowseTile(it, series.title, episodes) }
        }.filter { tile ->
            tile.series?.contains(term, ignoreCase = true) == true ||
                tile.film.identity.seriesYear?.let { year -> "${tile.series} $year".contains(term, ignoreCase = true) } == true
        }
        val episodes = (if (movieOnly == false) groups?.ungrouped.orEmpty() else items.filter(Film::episode))
            .filter { it.matchesLibraryQuery(term) }.map { BrowseTile(it) }
        val comparator = when (sort) {
            CinemaSort.TITLE_ASC -> compareBy<BrowseTile> { it.title.lowercase(Locale.ROOT) }
            CinemaSort.TITLE_DESC -> compareByDescending<BrowseTile> { it.title.lowercase(Locale.ROOT) }
            CinemaSort.MODIFIED -> compareByDescending<BrowseTile> {
                if (it.series == null) it.film.modified else it.episodes.maxOfOrNull(Film::modified) ?: 0L
            }.thenBy { it.title.lowercase(Locale.ROOT) }
        }
        when (movieOnly) {
            true -> listOf("" to movieTiles.sortedWith(comparator))
            false -> listOf("" to seriesTiles.sortedWith(comparator), "Ungrouped episodes" to episodes.sortedWith(comparator))
            null -> if (term.isEmpty()) emptyList() else listOf(
                "Movies" to movieTiles.sortedWith(comparator),
                "Series" to seriesTiles.sortedWith(comparator),
                "Episodes" to episodes.sortedWith(comparator),
            )
        }.filter { it.second.isNotEmpty() }
    }

    val title = when (movieOnly) { true -> "Movies"; false -> "TV Shows"; null -> "Search results" }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        val columns = when {
            width < 365f || (width < 510f && fontScale >= 1.30f) -> 2
            width < 600f -> 3
            else -> ((width - 36f) / if (fontScale >= 1.5f) 156f else 132f).toInt().coerceIn(3, 7)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (showHeading || movieOnly != null) item(key = "browse-heading", span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (showHeading) Text(title, modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium)
                    else Box(Modifier.weight(1f))
                    if (movieOnly != null) TextButton(onClick = { showSort = true }) {
                        Icon(painterResource(R.drawable.cinema_sort), contentDescription = null, modifier = Modifier
                            .padding(end = 8.dp).size(18.dp))
                        Text("Sort")
                    }
                }
            }
            if (sections.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    val headline = when {
                        movieOnly == null && term.isEmpty() -> "Find something to watch"
                        term.isNotEmpty() -> "No matching titles"
                        movieOnly == true -> "No movies yet"
                        else -> "No shows yet"
                    }
                    val body = when {
                        movieOnly == null && term.isEmpty() -> "Search movies, series and episodes in your library."
                        term.isNotEmpty() -> "Try a different title or clear your search."
                        movieOnly == true -> "Movies found in your library appear here."
                        else -> "Episodes use filenames like S01E02. Unrecognized files stay in your library."
                    }
                    Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(headline, style = MaterialTheme.typography.titleLarge)
                        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            for ((section, tiles) in sections) {
                if (section.isNotEmpty()) item(key = "section:$section", span = { GridItemSpan(maxLineSpan) }) {
                    Text(section, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                items(tiles, key = { entry ->
                    // Search may contain both a parent series and its own episodes.
                    "$section/${entry.key}"
                }) { tile ->
                    BrowsePoster(
                        tile, artwork, tmdb, savedKey, resumeAt, durationOf, isWatched,
                        onClick = { onDetails(tile.film, tile.series, tile.episodes) },
                    )
                }
            }
        }
    }
    if (showSort) ModalBottomSheet(onDismissRequest = { showSort = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).selectableGroup()) {
            Text("Sort library", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            CinemaSort.entries.forEach { choice ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected = sort == choice, role = Role.RadioButton) { sort = choice; showSort = false },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = sort == choice, onClick = null, modifier = Modifier.padding(end = 12.dp))
                    Text(choice.caption, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun BrowsePoster(
    tile: BrowseTile,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    resumeAt: (Film) -> Long,
    durationOf: (Film) -> Long,
    isWatched: (Film) -> Boolean,
    onClick: () -> Unit,
) {
    val film = tile.film
    val metadata = rememberCinemaMetadata(film, tmdb, savedKey, series = tile.series != null)
    val kind = if (tile.series != null) "TV series" else if (film.episode) "Episode" else "Movie"
    val position = if (tile.series == null) resumeAt(film) else 0L
    val duration = if (tile.series == null) durationOf(film) else 0L
    val watched = tile.series == null && isWatched(film)
    val score = metadata?.rating?.let(TmdbQuery::scoreLabel)
    val supporting = when {
        tile.series != null -> {
            val count = tile.episodes.mapNotNull { it.identity.season }.distinct().size
            val season = if (count == 1) "1 season" else "$count seasons"
            val episode = if (tile.episodes.size == 1) "1 episode" else "${tile.episodes.size} episodes"
            listOfNotNull("$season · $episode", film.identity.seriesYear?.toString(), score).joinToString(" · ")
        }
        watched -> listOfNotNull("Watched", score).joinToString(" · ")
        position > 0 && duration > position ->
            listOfNotNull("${(duration - position + 59_999) / 60_000} min left", score).joinToString(" · ")
        position > 0 -> listOfNotNull("Resume", score).joinToString(" · ")
        else -> listOfNotNull(metadata?.year?.takeIf(String::isNotBlank), score?.replace("TMDB ", "TMDB\u00a0"))
            .joinToString(" · ").ifBlank { kind }
    }
    val displayTitle = metadata?.title?.takeIf(String::isNotBlank) ?: tile.title
    val accessibility = listOfNotNull(
        if (tile.series != null) displayTitle else film.title, kind,
        if (tile.series != null) supporting else if (watched) "Watched" else if (position > 0) "Resume" else null,
        score.takeIf { tile.series == null },
    ).joinToString(", ")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = accessibility },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            CinemaArtworkContent(film, false, artwork, metadata,
                Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            if (duration > 0 && position > 0 && !watched) {
                val fraction = (position.toFloat() / duration).coerceIn(0f, 1f)
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
        Text(displayTitle, modifier = Modifier.clearAndSetSemantics {}, maxLines = 2,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        Text(supporting, modifier = Modifier.clearAndSetSemantics {}, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun CinemaSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { keyboard?.hide(); onBack() }) {
            Icon(painterResource(R.drawable.cinema_back), contentDescription = "Back")
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).focusRequester(focus),
            placeholder = { Text("Search your library") },
            leadingIcon = { Icon(painterResource(R.drawable.cinema_search), contentDescription = null) },
            trailingIcon = if (query.isBlank()) null else {
                { IconButton(onClick = { onQueryChange("") }) {
                    Icon(painterResource(R.drawable.cinema_close), contentDescription = "Clear search")
                } }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
}
