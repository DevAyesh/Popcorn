package io.github.devayesh.popcorn

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun CinemaHome(
    films: List<Film>, scanning: Boolean, message: String, artwork: VideoArtwork, tmdb: TmdbClient,
    apiKey: String?, resumeAt: (Film) -> Long, durationOf: (Film) -> Long, watched: (Film) -> Boolean,
    chooseFolder: () -> Unit, onPlay: (Film) -> Unit, onDetails: (Film) -> Unit,
    onSeriesDetails: (Film, String, List<Film>) -> Unit, state: LazyListState,
) {
    val sorted = remember(films) { films.sortedByDescending(Film::modified) }
    val inProgress = remember(films, resumeAt, watched) { sorted.asSequence().filter { !watched(it) && resumeAt(it) > 0 }.take(12).toList() }
    val feature = sorted.firstOrNull { it !in inProgress } ?: sorted.firstOrNull()
    val more = remember(films) {
        recentShelf(films, seriesKey = { it.identity.seriesKey?.takeIf { _ -> it.identity.seriesTitle != null } },
            fileKey = { it.uri.toString() }, modified = Film::modified, limit = 16)
    }
    val warning = message.takeIf { it.startsWith("Could not") || it.startsWith("No video files") || it.contains("first 10,000") }
    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (warning != null && films.isNotEmpty()) item("warning") {
            Text(warning, Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
        }
        if (feature == null) item("empty") {
            EmptyLibrary(scanning, warning, chooseFolder)
        } else {
            item("hero/${feature.uri}") {
                Feature(feature, artwork, tmdb, apiKey, resumeAt(feature), onPlay, onDetails)
            }
            if (inProgress.isNotEmpty()) item("resume") {
                Column(Modifier.padding(top = 18.dp)) {
                    SectionHeading("Continue watching")
                    Spacer(Modifier.height(8.dp))
                    if (inProgress.size == 1) {
                        val film = inProgress.first()
                        SingleResume(film, artwork, tmdb, apiKey, resumeAt(film), durationOf(film), onPlay)
                    } else {
                        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(inProgress, key = { it.uri.toString() }) { film ->
                                MultiResume(film, artwork, tmdb, apiKey, resumeAt(film), durationOf(film), onPlay)
                            }
                        }
                    }
                }
            }
            if (more.isNotEmpty()) item("recent") {
                Column(Modifier.padding(top = 24.dp)) {
                    SectionHeading("Recently modified")
                    Spacer(Modifier.height(9.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(more, key = { it.key }, contentType = { if (it.series) "series" else "movie" }) { tile ->
                            val film = tile.representative
                            val title = film.identity.seriesTitle.takeIf { tile.series } ?: film.title
                            val label = if (tile.series) "$title, TV series, ${tile.members.size} local episodes" else title
                            Column(Modifier.width(108.dp).clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) {
                                    if (tile.series) onSeriesDetails(film, title, tile.members) else onDetails(film)
                                }.semantics { contentDescription = label }) {
                                CinemaArtworkContent(film, false, artwork,
                                    rememberCinemaMetadata(film, tmdb, apiKey, series = tile.series),
                                    Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)))
                                Text(title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(text, Modifier.padding(horizontal = 18.dp).semantics { heading() },
        style = MaterialTheme.typography.titleLarge)
}

private fun episodeLine(film: Film): String? = listOfNotNull(
    film.identity.season?.let { if (it == 0) "Specials" else "Season $it" },
    film.identity.episodeNumber?.let { "Episode $it" },
).joinToString(" · ").takeIf(String::isNotBlank)

private fun prettyTitle(film: Film) = film.identity.seriesTitle ?: film.title

@Composable
private fun Feature(
    film: Film, artwork: VideoArtwork, tmdb: TmdbClient, key: String?, position: Long,
    onPlay: (Film) -> Unit, onDetails: (Film) -> Unit
) {
    val meta = rememberCinemaMetadata(film, tmdb, key, wide = true)
    val colors = MaterialTheme.colorScheme
    val config = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val compact = config.screenWidthDp < 352 || fontScale >= 1.3f
    val imageHeight = (config.screenHeightDp * .34f).coerceIn(166f, if (config.screenWidthDp >= 640) 290f else 252f).dp
    val title = if (film.episode) prettyTitle(film) else meta?.title?.takeIf(String::isNotBlank) ?: prettyTitle(film)
    val info = listOfNotNull(episodeLine(film), meta?.year?.takeIf(String::isNotBlank),
        meta?.genres?.firstOrNull(), meta?.runtimeMinutes?.let { "$it min" },
        meta?.rating?.let(TmdbQuery::scoreLabel)).take(3).joinToString("   ·   ")
    // Artwork and copy share the same continuous surface; a short tonal ramp is confined to the art.
    Box(Modifier.fillMaxWidth()) {
        CinemaArtworkContent(film, true, artwork, meta, Modifier.fillMaxWidth().height(imageHeight))
        Box(Modifier.fillMaxWidth().height(imageHeight).background(Brush.verticalGradient(
            0f to Color.Transparent, .48f to Color.Transparent, 1f to colors.background)))
        Column(Modifier.fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = if (compact) imageHeight else imageHeight - 49.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                color = colors.onBackground, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (info.isNotBlank()) Text(info, Modifier.padding(top = 4.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { onPlay(film) }, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(13.dp)) {
                    Icon(painterResource(R.drawable.cinema_play), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(if (position > 0) "Resume" else "Play", style = MaterialTheme.typography.labelLarge)
                }
                FilledTonalButton(onClick = { onDetails(film) }, modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(13.dp)) {
                    Text("Details", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun SingleResume(
    film: Film, artwork: VideoArtwork, tmdb: TmdbClient, key: String?, position: Long, duration: Long, play: (Film) -> Unit
) {
    val small = LocalConfiguration.current.screenWidthDp < 352 || LocalDensity.current.fontScale > 1.45f
    val colors = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp), shape = RoundedCornerShape(15.dp),
        color = colors.surfaceVariant, onClick = { play(film) }) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CinemaArtwork(film, true, artwork, tmdb, key, Modifier.weight(if (small) .34f else .45f)
                .aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(if (small) .66f else .55f).padding(start = 12.dp)) {
                Text(prettyTitle(film), style = MaterialTheme.typography.titleMedium, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(episodeLine(film), resumeText(position, duration)).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Progress(position, duration, Modifier.padding(top = 7.dp))
                Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.cinema_play), null, Modifier.size(16.dp), tint = colors.onPrimaryContainer)
                    Text("Resume", Modifier.padding(start = 4.dp), color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun MultiResume(
    film: Film, artwork: VideoArtwork, tmdb: TmdbClient, key: String?, position: Long, duration: Long, play: (Film) -> Unit
) {
    Column(Modifier.widthIn(min = 140.dp, max = 188.dp).width(178.dp).clip(RoundedCornerShape(10.dp))
        .clickable(role = Role.Button) { play(film) }) {
        CinemaArtwork(film, true, artwork, tmdb, key,
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
        Progress(position, duration, Modifier.padding(top = 3.dp))
        Text(prettyTitle(film), Modifier.padding(top = 5.dp), style = MaterialTheme.typography.titleSmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(episodeLine(film), resumeText(position, duration)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

@Composable
private fun Progress(position: Long, duration: Long, modifier: Modifier = Modifier) {
    if (duration <= 0 || position <= 0) return
    val fraction = (position.toFloat() / duration).coerceIn(0f, 1f)
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
        .background(colors.outlineVariant)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(colors.primary))
    }
}

private fun resumeText(position: Long, duration: Long): String? = when {
    position <= 0 -> null
    duration > position -> "${(duration - position + 59_999) / 60_000} min left"
    else -> "At ${position / 60_000}:${(position / 1000 % 60).toString().padStart(2, '0')}"
}

@Composable
private fun EmptyLibrary(scanning: Boolean, warning: String?, chooseFolder: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 34.dp), horizontalAlignment = Alignment.Start) {
        androidx.compose.foundation.Image(painterResource(R.drawable.popcorn_logo), null, Modifier.size(53.dp))
        Spacer(Modifier.height(16.dp))
        Text(if (scanning) "Scanning your media" else "Your library is empty",
            style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(warning ?: if (scanning) "Finding movies and TV episodes in your folder."
            else "Choose a folder to start watching. Your videos stay on this device.",
            Modifier.padding(top = 7.dp), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        if (scanning) LinearProgressIndicator(Modifier.widthIn(max = 220.dp).fillMaxWidth())
        else Button(onClick = chooseFolder, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(13.dp)) { Text("Choose folder") }
    }
}
