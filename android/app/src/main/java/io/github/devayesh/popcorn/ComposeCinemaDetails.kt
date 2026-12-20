package io.github.devayesh.popcorn

import android.graphics.Bitmap
import android.view.View
import android.widget.ImageView
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val episodeInfo = remember(film.name) { LibraryRules.episodeInfo(film.name) }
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
    val seasons = remember(episodes) {
        episodes.distinctBy(Film::uri).groupBy { LibraryRules.episodeInfo(it.name)?.season }
            .entries.sortedBy { it.key ?: Int.MAX_VALUE }
    }
    var selectedSeason by rememberSaveable(seriesTitle, film.uri.toString()) { mutableIntStateOf(0) }
    val activeSeason = selectedSeason.coerceIn(0, seasons.lastIndex.coerceAtLeast(0))
    val orderedEpisodes = remember(seasons, activeSeason) {
        seasons.getOrNull(activeSeason)?.value.orEmpty().sortedWith(
            compareBy<Film> { LibraryRules.episodeInfo(it.name)?.number ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase(Locale.ROOT) }
        )
    }

    val selectedSeasonNumber = seasons.getOrNull(activeSeason)?.key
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

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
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
                            }
                            if (!isSeries && isWatched(film)) DetailNote("Watched")
                            if (position > 0) {
                                DetailProgress(position, duration)
                                DetailNote(if (duration > position) "${detailTime(duration - position)} remaining"
                                    else "Resume at ${detailTime(position)}")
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
                                DetailSeasonTabs(seasons.map { it.key }, activeSeason) { selectedSeason = it }
                                DetailNote("${orderedEpisodes.size} local ${if (orderedEpisodes.size == 1) "episode" else "episodes"}")
                                seasonMetadata?.let { SeasonMetadata(it) }
                            }
                        }
                        items(orderedEpisodes, key = { "episode:${it.uri}" }) { episode ->
                            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                                DetailEpisodeRow(episode, artwork, tmdb, savedKey, resumeAt, durationOf, isWatched, onEpisode, onPlay)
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
        key(film.uri, artwork) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    ImageView(context).also { image ->
                        image.scaleType = ImageView.ScaleType.CENTER_CROP
                        image.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        artwork.bind(image, film.uri)
                    }
                },
            )
        }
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
private fun DetailSeasonTabs(seasons: List<Int?>, activeIndex: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (seasons.size > 1) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(seasons.size) { index ->
                val season = seasons[index]
                val active = index == activeIndex
                TextButton(
                    onClick = { onSelect(index) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = active },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        season?.let { "Season $it" } ?: "Other episodes",
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
    } else {
        DetailNote(seasons.firstOrNull()?.let { "Season $it" } ?: "Other episodes")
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
private fun DetailEpisodeRow(
    episode: Film,
    artwork: VideoArtwork,
    tmdb: TmdbClient,
    savedKey: String?,
    resumeAt: (Film) -> Long,
    durationOf: (Film) -> Long,
    isWatched: (Film) -> Boolean,
    onEpisode: (Film) -> Unit,
    onPlay: (Film) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val info = remember(episode.name) { LibraryRules.episodeInfo(episode.name) }
    val position = resumeAt(episode).coerceAtLeast(0L)
    val duration = durationOf(episode).coerceAtLeast(0L)
    val metadata = rememberCinemaMetadata(episode, tmdb, savedKey)
    val episodeTitle = metadata?.title?.takeIf(String::isNotBlank) ?: info?.episodeTitle ?: episode.title
    val facts = listOfNotNull(
        info?.let { "Episode ${it.number}" },
        duration.takeIf { it > 0 }?.let(::detailTime) ?: metadata?.runtimeMinutes?.let { "$it min" },
        metadata?.rating?.let(TmdbQuery::scoreLabel),
        if (isWatched(episode)) "Watched" else position.takeIf { it > 0 }?.let { "Resume at ${detailTime(it)}" }
    )
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = { onEpisode(episode) })
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailsArtwork(
                    episode, artwork, metadata?.backdrop, Modifier.width(72.dp).aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(6.dp)),
                )
                Column(Modifier.weight(1f)) {
                    Text(episodeTitle, style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
                    if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (position > 0 && duration > 0) {
                        Spacer(Modifier.height(4.dp))
                        DetailProgress(position, duration)
                    }
                }
            }
            IconButton(onClick = { onPlay(episode) }, modifier = Modifier.size(48.dp)) {
                Icon(
                    painterResource(R.drawable.cinema_play),
                    contentDescription = "${if (position > 0) "Resume" else "Play"} $episodeTitle",
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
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
