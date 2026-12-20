package io.github.devayesh.popcorn

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale

/** A Compose destination above the browse shell. Local media is available without an account/key. */
@Composable
internal fun ComposeCinemaDetails(
    film: Film,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    resumeAt: (Film) -> Long,
    durationOf: (Film) -> Long,
    isWatched: (Film) -> Boolean,
    onPlay: (Film) -> Unit,
    onBack: () -> Unit,
    seriesTitle: String? = null,
    episodes: List<Film> = emptyList(),
    onEpisode: (Film) -> Unit = {},
    onWatched: (List<Film>, Boolean) -> Unit,
    onSeriesWatched: (List<Film>, Boolean) -> WatchHistoryPolicy.BulkUndo?,
    onUndoSeriesWatched: (WatchHistoryPolicy.BulkUndo) -> Unit,
    gridPreference: () -> Boolean,
    onGridPreference: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val episodeInfo = film.episodeInfo
    val isSeries = seriesTitle != null
    val position = resumeAt(film).coerceAtLeast(0L)
    val duration = durationOf(film).coerceAtLeast(0L)
    val revision by tmdb.revision.collectAsStateWithLifecycle()
    var response by remember(film.uri, film.identity, savedKey, isSeries, tmdb, revision) {
        mutableStateOf<TmdbClient.Response<TmdbClient.Metadata>?>(null)
    }
    var retry by remember(film.uri, savedKey) { mutableIntStateOf(0) }
    var fixMatch by rememberSaveable(film.uri.toString()) { mutableStateOf(false) }
    DisposableEffect(film.uri, film.identity, isSeries, savedKey, tmdb, retry, revision) {
        val receive: (TmdbClient.Response<TmdbClient.Metadata>) -> Unit = { response = it }
        val cancel = if (savedKey != null && isSeries) tmdb.findSeries(film, savedKey, receive)
            else if (savedKey != null) tmdb.find(film, savedKey, receive) else null
        onDispose { cancel?.invoke() }
    }
    val metadata = response?.value
    val title = metadata?.title?.takeIf(String::isNotBlank) ?: seriesTitle
        ?: episodeInfo?.episodeTitle?.takeIf(String::isNotBlank) ?: film.title
    val type = if (isSeries) "Series" else if (film.episode) "Episode" else "Movie"
    var fileOpen by rememberSaveable(film.uri.toString()) { mutableStateOf(false) }
    val localEpisodes = remember(episodes) { episodes.distinctBy { it.uri } }
    val seasons = remember(localEpisodes) {
        localEpisodes.groupBy { it.identity.season }
            .entries.sortedBy { seasonSortKey(it.key) }
    }
    val listState = rememberLazyListState()
    val firstSeason = seasons.firstOrNull()?.key ?: Int.MAX_VALUE
    var desiredSeason by rememberSaveable { mutableIntStateOf(firstSeason) }
    val targetSeason = desiredSeason.takeIf { token -> seasons.any { (it.key ?: Int.MAX_VALUE) == token } }
        ?: firstSeason
    var displayedSeason by remember { mutableIntStateOf(targetSeason) }
    val activeSeason = seasons.firstOrNull { (it.key ?: Int.MAX_VALUE) == displayedSeason } ?: seasons.firstOrNull()
    val selectedSeasonNumber = activeSeason?.key
    val orderedEpisodes = remember(activeSeason) { activeSeason?.value.orEmpty().sortedWith(localEpisodeOrder) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var grid by remember { mutableStateOf(gridPreference()) }
    var watchScope by remember { mutableStateOf<Pair<String, List<Film>>?>(null) }
    var confirmSeriesUnwatch by remember { mutableStateOf(false) }
    var pendingSeriesUndo by remember { mutableStateOf<WatchHistoryPolicy.BulkUndo?>(null) }
    val seriesSnackbar = remember { SnackbarHostState() }
    val seriesWatchedCount = remember(localEpisodes, isWatched) {
        if (isSeries) localEpisodes.count(isWatched) else 0
    }
    LaunchedEffect(pendingSeriesUndo) {
        val undo = pendingSeriesUndo ?: return@LaunchedEffect
        val result = seriesSnackbar.showSnackbar(
            message = if (undo.requestedWatched) "Series marked watched" else "Series marked unwatched",
            actionLabel = "Undo",
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite,
        )
        if (result == SnackbarResult.ActionPerformed) onUndoSeriesWatched(undo)
        if (pendingSeriesUndo == undo) pendingSeriesUndo = null
    }
    val opacity = remember { Animatable(1f) }
    val offset = remember { Animatable(0f) }
    val distance = with(LocalDensity.current) { 8.dp.toPx() }
    LaunchedEffect(targetSeason, distance) {
        if (displayedSeason != targetSeason) {
            coroutineScope {
                launch { opacity.animateTo(0f, tween(105)) }
                launch { offset.animateTo(-distance, tween(105)) }
            }
            displayedSeason = targetSeason
            offset.snapTo(distance)
        }
        coroutineScope {
            launch { opacity.animateTo(1f, tween(150)) }
            launch { offset.animateTo(0f, tween(150)) }
        }
    }
    var seasonMetadata by remember(film.identity.matchScope, selectedSeasonNumber, savedKey, revision) {
        mutableStateOf<TmdbClient.Metadata?>(null)
    }
    DisposableEffect(film.identity.matchScope, selectedSeasonNumber, savedKey, tmdb, revision) {
        val cancel = if (isSeries && selectedSeasonNumber != null && savedKey != null)
            tmdb.findSeason(film, selectedSeasonNumber, savedKey) { seasonMetadata = it.value } else null
        onDispose { cancel?.invoke() }
    }
    if (fixMatch && savedKey != null) {
        TmdbMatchDialog(film, savedKey, tmdb, response?.manual == true) { fixMatch = false }
    }

    if (sheetOpen && seasons.isNotEmpty()) {
        SeasonsSheet(seasons, selectedSeasonNumber, isWatched, onSelect = { season ->
            desiredSeason = season ?: Int.MAX_VALUE
            sheetOpen = false
        }, onDismiss = { sheetOpen = false })
    }
    watchScope?.let { (name, files) ->
        BulkWatchedDialog(name, files, onDismiss = { watchScope = null }) { watched ->
            onWatched(files, watched)
            watchScope = null
        }
    }
    if (confirmSeriesUnwatch) {
        AlertDialog(
            onDismissRequest = { confirmSeriesUnwatch = false },
            title = { Text("Mark series unwatched?") },
            text = {
                Text("Mark all ${localEpisodes.size} local episodes in this series unwatched, across ${seasons.size} ${if (seasons.size == 1) "season" else "seasons"}. Playback positions are kept.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSeriesUnwatch = false
                    onSeriesWatched(localEpisodes, false)?.let { pendingSeriesUndo = it }
                }) { Text("Mark unwatched") }
            },
            dismissButton = { TextButton(onClick = { confirmSeriesUnwatch = false }) { Text("Cancel") } },
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val gridColumns = episodeGridColumns(minOf(maxWidth, 900.dp).value, LocalDensity.current.fontScale)
        val columns = if (grid) gridColumns else 1
        val rows = remember(orderedEpisodes, columns) { orderedEpisodes.chunked(columns) }
        fun setGrid(next: Boolean) {
            if (next == grid) return
            val oldIndex = listState.firstVisibleItemIndex
            val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == oldIndex }?.key
            val rowIndex = rows.indexOfFirst { "episode:${it.first().uri}" == key }
            if (rowIndex >= 0) {
                val nextColumns = if (next) gridColumns else 1
                // Anchor the currently visible episode, not the old row number.
                val target = oldIndex - rowIndex + episodeAnchorRow(rowIndex, columns, nextColumns)
                listState.requestScrollToItem(target, listState.firstVisibleItemScrollOffset)
            }
            grid = next
            onGridPreference(next)
        }
        val heroHeight = minOf(maxWidth * .58f, maxHeight * .52f, 450.dp).coerceAtLeast(168.dp)
        Column(Modifier.fillMaxSize()) {
            Surface(color = colors.surface) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.cinema_back), contentDescription = "Back")
                    }
                    Text(
                        if (isSeries) "Series" else "Details",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    Modifier.widthIn(max = 900.dp).fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    item("hero") {
                        Box(Modifier.fillMaxWidth().height(heroHeight)) {
                            DetailsArtwork(film, artwork, metadata?.backdrop, Modifier.fillMaxSize())
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .78f))
                                    )
                                )
                            )
                            val kicker = when {
                                isSeries -> "${episodes.size} local ${if (episodes.size == 1) "episode" else "episodes"}"
                                episodeInfo != null -> "Season ${episodeInfo.season}, episode ${episodeInfo.number}"
                                else -> type
                            }
                            Text(
                                kicker,
                                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 14.dp),
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    item("title") {
                        Column(
                            Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, end = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                                metadata?.poster?.let { bitmap ->
                                    Image(
                                        bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.width(72.dp).aspectRatio(2f / 3f)
                                            .clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        title,
                                        color = colors.onBackground,
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    val attrs = listOfNotNull(
                                        if (!isSeries && film.episode) metadata?.airDate?.takeIf(String::isNotBlank)
                                            ?: metadata?.year?.takeIf(String::isNotBlank)
                                        else metadata?.year?.takeIf(String::isNotBlank),
                                        metadata?.rating?.let(TmdbQuery::scoreLabel),
                                        metadata?.runtimeMinutes?.let { "$it min" },
                                    )
                                    if (attrs.isNotEmpty()) DetailNote(attrs.joinToString("  ·  "))
                                    val genres = metadata?.genres.orEmpty().filter(String::isNotBlank)
                                    if (genres.isNotEmpty()) DetailNote(genres.joinToString("  ·  "))
                                }
                                if (!isSeries) {
                                    WatchedCheck(isWatched(film), title, { onWatched(listOf(film), !isWatched(film)) })
                                }
                            }
                            if (position > 0) {
                                DetailProgress(position, duration)
                                DetailNote(if (duration > position) "${detailTime(duration - position)} remaining"
                                    else "Resume at ${detailTime(position)}")
                            }
                            if (isSeries && localEpisodes.isNotEmpty()) {
                                SeriesWatchProgress(
                                    watched = seriesWatchedCount, total = localEpisodes.size, seasons = seasons.size,
                                    onMarkAll = { onSeriesWatched(localEpisodes, true)?.let { pendingSeriesUndo = it } },
                                    onConfirmUnwatch = { confirmSeriesUnwatch = true },
                                )
                            }
                            Button(
                                onClick = { onPlay(film) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(painterResource(R.drawable.cinema_play), contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(if (position > 0) "Resume" else "Play")
                            }
                            metadata?.imdbId?.let { id ->
                                TmdbQuery.imdbId(id)?.let { imdb ->
                                    OutlinedButton(
                                        onClick = { openCinemaLink(context, "https://www.imdb.com/title/$imdb/") },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onPrimaryContainer),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(10.dp),
                                    ) { Text("View on IMDb") }
                                }
                            }
                        }
                    }

                    if (metadata?.description?.isNotBlank() == true) {
                        item("overview") {
                            DetailSection("Overview") {
                                Text(metadata.description, style = MaterialTheme.typography.bodyLarge,
                                    color = colors.onBackground)
                            }
                        }
                    }
                    val cast = metadata?.cast.orEmpty().take(8)
                    if (cast.isNotEmpty()) {
                        item("cast") {
                            DetailSection("Cast") {
                                for (credit in cast) {
                                    Text(credit.name, style = MaterialTheme.typography.bodyLarge,
                                        color = colors.onBackground)
                                    credit.character?.takeIf(String::isNotBlank)?.let { DetailNote(it) }
                                }
                            }
                        }
                    }
                    if (!savedKey.isNullOrBlank()) {
                        item("metadata") {
                            Column(Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp)) {
                                when {
                                    response == null -> DetailNote("Loading TMDB details…")
                                    response?.note != null -> {
                                        val note = response?.note.orEmpty()
                                        DetailNote(note)
                                        if (note.startsWith("Still loading")) TextButton(onClick = { retry++ }) {
                                            Text("Retry")
                                        }
                                    }
                                }
                                if (metadata != null) DetailNote("Metadata provided by TMDB")
                                if (response?.manual == true) DetailNote("Manually matched")
                                if (isSeries || !film.episode || film.seriesKey == null) {
                                    TextButton(onClick = { fixMatch = true }) { Text("Fix match") }
                                }
                            }
                        }
                    }
                    if (seasons.isNotEmpty()) {
                        item("episodes") {
                            DetailSection("Episodes") {
                                EpisodeControls(selectedSeasonNumber, sheetOpen, grid,
                                    open = { sheetOpen = true }, onGrid = ::setGrid)
                                Column(Modifier.graphicsLayer {
                                    alpha = opacity.value
                                    translationY = offset.value
                                }) {
                                    val watchedCount = remember(orderedEpisodes, isWatched) { orderedEpisodes.count(isWatched) }
                                    EpisodeSeasonSummary(
                                        total = orderedEpisodes.size, watched = watchedCount,
                                        onManage = { watchScope = seasonTitle(selectedSeasonNumber) to orderedEpisodes },
                                    )
                                    seasonMetadata?.let { SeasonMetadata(it) }
                                }
                            }
                        }
                        items(rows, key = { "episode:${it.first().uri}" }, contentType = { if (grid) "episode-grid" else "episode-list" }) { row ->
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = if (grid) 4.dp else 0.dp)
                                    .graphicsLayer {
                                        alpha = opacity.value
                                        translationY = offset.value
                                    },
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                row.forEach { episode ->
                                    key(episode.uri) {
                                        val rowKey = "episode:${row.first().uri}"
                                        val priority by remember(listState, rowKey) {
                                            derivedStateOf {
                                                if (listState.layoutInfo.visibleItemsInfo.any { it.key == rowKey }) VideoArtwork.Priority.VISIBLE
                                                else VideoArtwork.Priority.PREFETCH
                                            }
                                        }
                                        CompositionLocalProvider(LocalVideoPriority provides priority) {
                                            DetailEpisodeItem(episode, artwork, tmdb, savedKey, resumeAt, durationOf,
                                                isWatched, onEpisode, onPlay, onWatched, grid, Modifier.weight(1f))
                                        }
                                    }
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    if (!isSeries) {
                        item("file") {
                            DetailSection("On this device") {
                                Surface(
                                    color = colors.surface,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column {
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable(role = Role.Button) { fileOpen = !fileOpen }
                                                .semantics { stateDescription = if (fileOpen) "Expanded" else "Collapsed" }
                                                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(painterResource(R.drawable.cinema_info), contentDescription = null)
                                            Text("File information", modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall)
                                            Text(if (fileOpen) "Hide" else "Show", color = colors.onPrimaryContainer,
                                                style = MaterialTheme.typography.labelLarge)
                                        }
                                        AnimatedVisibility(visible = fileOpen) {
                                            Column(
                                                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                DetailNote("File name")
                                                Text(film.name, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                                                if (duration > 0) DetailNote("Duration ${detailTime(duration)}")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(seriesSnackbar, Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp))
    }
}

@Composable
private fun DetailSection(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, top = 24.dp, end = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold,
        )
        content()
    }
}

@Composable
private fun DetailNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DetailsArtwork(film: Film, artwork: VideoArtwork, remote: Bitmap?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(if (film.episode) R.drawable.nav_shows else R.drawable.nav_movies),
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = colors.onSurfaceVariant,
        )
        CinemaLocalFrame(film, artwork, needed = remote == null, modifier = Modifier.fillMaxSize())
        AnimatedVisibility(visible = remote != null, enter = fadeIn(tween(210))) {
            remote?.let { bitmap ->
                Image(
                    bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun SeasonMetadata(metadata: TmdbClient.Metadata) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        metadata.poster?.let { poster ->
            Image(remember(poster) { poster.asImageBitmap() }, null, Modifier.width(54.dp)
                .aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (metadata.title.isNotBlank()) Text(metadata.title, style = MaterialTheme.typography.titleSmall)
            if (metadata.airDate.isNotBlank()) DetailNote("Aired ${metadata.airDate}")
            if (metadata.description.isNotBlank()) {
                Text(metadata.description, style = MaterialTheme.typography.bodySmall,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TmdbMatchDialog(film: Film, key: String, tmdb: TmdbClient, canReset: Boolean, onDismiss: () -> Unit) {
    var query by rememberSaveable(film.identity.matchScope) { mutableStateOf(TmdbQuery.fromFilm(film).text) }
    var submitted by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<TmdbClient.Response<List<TmdbClient.ManualCandidate>>?>(null) }
    var selectedId by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    DisposableEffect(submitted, attempt, film.identity.matchScope, key) {
        var live = true
        if (attempt > 0) tmdb.manualCandidates(film, submitted, key) { if (live) result = it }
        onDispose { live = false }
    }
    fun save(id: Int?) {
        saving = true
        note = null
        tmdb.setManualMatch(film, id) { response ->
            saving = false
            if (response.value == true) onDismiss() else note = response.note
        }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Fix match") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (film.episode) "Choose a series to apply it to all local seasons in this group."
                    else "Choose the TMDB movie that matches this file.")
                OutlinedTextField(query, { query = it.take(160) }, label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !saving)
                TextButton(onClick = {
                    result = null
                    selectedId = null
                    submitted = query.trim()
                    attempt++
                }, enabled = !saving && query.isNotBlank()) { Text("Search TMDB") }
                when {
                    result == null && attempt > 0 -> DetailNote("Searching…")
                    result?.note != null -> DetailNote(result?.note.orEmpty())
                    result?.value?.isEmpty() == true -> DetailNote("No matches found.")
                }
                val choices = result?.value.orEmpty()
                if (choices.isNotEmpty()) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        items(choices, key = { it.result.id }) { item ->
                            val candidate = item.result
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clickable(role = Role.RadioButton, enabled = !saving) { selectedId = candidate.id }
                                .semantics { selected = selectedId == candidate.id }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RadioButton(selectedId == candidate.id, onClick = null, enabled = !saving)
                                item.poster?.let { poster ->
                                    Image(remember(poster) { poster.asImageBitmap() }, null, Modifier.width(32.dp)
                                        .aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp)),
                                        contentScale = ContentScale.Crop)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(candidate.title, style = MaterialTheme.typography.titleSmall)
                                    candidate.year?.let { DetailNote(it.toString()) }
                                }
                            }
                        }
                    }
                }
                if (canReset) TextButton(onClick = { save(null) }, enabled = !saving) { Text("Reset manual match") }
                note?.let { DetailNote(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = { selectedId?.let(::save) }, enabled = !saving && selectedId != null) {
                Text("Apply match")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

@Composable
private fun DetailEpisodeItem(
    episode: Film,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    resumeAt: (Film) -> Long,
    durationOf: (Film) -> Long,
    isWatched: (Film) -> Boolean,
    onEpisode: (Film) -> Unit,
    onPlay: (Film) -> Unit,
    onWatched: (List<Film>, Boolean) -> Unit,
    grid: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val info = episode.episodeInfo
    val position = resumeAt(episode).coerceAtLeast(0L)
    val duration = durationOf(episode).coerceAtLeast(0L)
    val compactEpisode = !grid && with(LocalDensity.current) { 72.dp.roundToPx() <= 300 }
    val metadata = rememberCinemaMetadata(episode, tmdb, savedKey, compactEpisode = compactEpisode)
    val watched = isWatched(episode)
    val episodeTitle = metadata?.title?.takeIf(String::isNotBlank)
        ?: info?.episodeTitle?.takeIf(String::isNotBlank)
        ?: info?.let { "Episode ${it.number}" } ?: episode.title
    val numberedTitle = info?.let { "Episode ${it.number}" }
    val facts = listOfNotNull(
        numberedTitle?.takeUnless { it.equals(episodeTitle, ignoreCase = true) },
        duration.takeIf { it > 0 }?.let(::detailTime) ?: metadata?.runtimeMinutes?.let { "$it min" },
        metadata?.rating?.let(TmdbQuery::scoreLabel),
        position.takeIf { it > 0 && !watched }?.let { "Resume at ${detailTime(it)}" }
    )
    val toggle: () -> Unit = { onWatched(listOf(episode), !watched) }
    val playLabel = "${if (position > 0) "Resume" else "Play"} ${numberedTitle ?: episodeTitle}"
    val text: @Composable (Modifier) -> Unit = { textModifier ->
        Column(textModifier) {
            Text(episodeTitle, style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
            if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    if (grid) {
        Surface(modifier, color = colors.surface, shape = RoundedCornerShape(12.dp)) {
            Column {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                    DetailsArtwork(episode, artwork, metadata?.backdrop, Modifier.fillMaxSize()
                        .clickable(role = Role.Button, onClickLabel = "Open $episodeTitle") { onEpisode(episode) })
                    WatchedCheck(watched, numberedTitle ?: episodeTitle, toggle, Modifier.align(Alignment.TopEnd), overArtwork = true)
                }
                if (position > 0 && duration > 0 && !watched) DetailProgress(position, duration)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    text(Modifier.weight(1f).heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "Open $episodeTitle") { onEpisode(episode) }
                        .padding(start = 8.dp, top = 6.dp, bottom = 6.dp))
                    IconButton(onClick = { onPlay(episode) }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.cinema_play), contentDescription = playLabel)
                    }
                }
            }
        }
    } else {
        Column(modifier) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = { onEpisode(episode) })
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DetailsArtwork(episode, artwork, metadata?.backdrop,
                        Modifier.width(72.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)))
                    text(Modifier.weight(1f))
                }
                IconButton(onClick = { onPlay(episode) }, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.cinema_play), contentDescription = playLabel)
                }
                WatchedCheck(watched, numberedTitle ?: episodeTitle, toggle)
            }
            if (position > 0 && duration > 0 && !watched) DetailProgress(position, duration)
            HorizontalDivider(color = colors.outlineVariant)
        }
    }
}

@Composable
private fun DetailProgress(position: Long, duration: Long) {
    if (duration > 0) {
        val fraction = (position.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(3.dp))
    }
}

private fun detailTime(millis: Long): String {
    val total = millis / 1000
    val seconds = total % 60
    val minutes = total / 60 % 60
    val hours = total / 3600
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}
