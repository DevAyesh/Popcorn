package io.github.devayesh.popcorn

import android.content.Context
import android.net.Uri
import android.graphics.PointF
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class Film(val uri: Uri, val name: String, val modified: Long = 0) {
    val title = LibraryRules.title(name)
    val episode = LibraryRules.isEpisode(name)
}

internal enum class LibraryPage(val title: String, val icon: Int, val selected: Int) {
    HOME("Home", R.drawable.nav_home, R.drawable.cinema_home_selected),
    MOVIES("Movies", R.drawable.nav_movies, R.drawable.cinema_movies_selected),
    SHOWS("TV Shows", R.drawable.nav_shows, R.drawable.cinema_shows_selected),
    SETTINGS("Settings", R.drawable.nav_settings, R.drawable.cinema_settings_selected)
}

internal data class LibraryUiState(
    val page: LibraryPage = LibraryPage.HOME,
    val query: String = "",
    val search: Boolean = false,
    val films: List<Film> = emptyList(),
    val message: String = "",
    val folder: String? = null,
    val scanning: Boolean = false,
    val revision: Int = 0
)

internal class CinemaLibraryModel : ViewModel() {
    private val mutable = MutableStateFlow(LibraryUiState())
    val ui: StateFlow<LibraryUiState> = mutable.asStateFlow()
    fun transform(action: (LibraryUiState) -> LibraryUiState) = mutable.update(action)
}

/** The UI observes a lifecycle-aware snapshot; SAF, preferences and Media3 keep their existing owners. */
internal class LibraryScreen(
    private val context: Context,
    initialPage: LibraryPage,
    startQuery: String,
    private val model: CinemaLibraryModel,
    dark: Boolean,
    appearance: String,
    launchBrand: Boolean,
    private val choose: () -> Unit,
    private val refresh: () -> Unit,
    private val setAppearance: (String, PointF?) -> Unit,
    private val resumeAt: (Film) -> Long,
    private val durationOf: (Film) -> Long,
    private val isWatched: (Film) -> Boolean,
    private val play: (Film) -> Unit,
    private val artwork: VideoArtwork,
    private val tmdb: TmdbClient,
    private val savedKey: () -> String?,
    private val saveKey: (String?) -> Unit,
) {
    private data class Detail(val film: Film, val series: String?, val episodes: List<Film>)
    private data class DestinationKey(val page: LibraryPage, val search: Boolean)
    private var darkTheme by mutableStateOf(dark)
    private var themePreference by mutableStateOf(appearance)
    private var brandInFlight by mutableStateOf(launchBrand)
    private var brandBounds by mutableStateOf<Pair<Rect, Rect>?>(null)
    val isScanning get() = model.ui.value.scanning

    fun updateAppearance(preference: String, dark: Boolean) {
        themePreference = preference
        darkTheme = dark
    }
    private var details by mutableStateOf<List<Detail>>(emptyList())
    val page get() = model.ui.value.page
    val query get() = model.ui.value.query

    init {
        model.transform { it.copy(page = initialPage, query = startQuery, search = startQuery.isNotBlank()) }
    }

    val view = ComposeView(context).apply {
        id = R.id.popcorn_compose_library
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            CinemaComposeTheme(dark = darkTheme) { Library() }
        }
    }

    fun update(films: List<Film>, message: String, canChoose: Boolean = true,
               folderName: String? = null, preserve: Boolean = false) {
        model.transform {
            it.copy(films = if ((!canChoose || preserve) && it.films.isNotEmpty()) it.films else films,
                message = message, scanning = !canChoose, folder = folderName ?: it.folder)
        }
    }
    fun updateResume() = model.transform { it.copy(revision = it.revision + 1) }

    fun cancelLaunch() { brandInFlight = false }

    fun back(): Boolean {
        if (brandInFlight) { brandInFlight = false; return true }
        if (details.isNotEmpty()) { details = details.dropLast(1); return true }
        if (model.ui.value.search) { closeSearch(); return true }
        if (page != LibraryPage.HOME) { changePage(LibraryPage.HOME); return true }
        return false
    }

    private fun closeSearch() = model.transform { it.copy(search = false, query = "") }
    private fun changePage(page: LibraryPage) = model.transform { it.copy(page = page, search = false, query = "") }
    private fun openDetail(film: Film, series: String? = null, episodes: List<Film> = emptyList()) {
        details = details + Detail(film, series, episodes)
    }

    @Composable
    private fun Library() {
        val state by model.ui.collectAsStateWithLifecycle()
        val configuration = LocalConfiguration.current
        val useRail = configuration.screenWidthDp >= 640
        val directionMode = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val navState = DestinationKey(state.page, state.search)
        val slideDistance = with(LocalDensity.current) { 24.dp.roundToPx() }
        val home = rememberLazyListState()
        val movies = rememberLazyGridState()
        val shows = rememberLazyGridState()
        val search = rememberLazyGridState()
        val scope = rememberCoroutineScope()
        val destinationState = rememberSaveableStateHolder()
        val onDestination: (LibraryPage) -> Unit = { next ->
            if (state.page == next && !state.search) scope.launch {
                when (next) {
                    LibraryPage.HOME -> home.animateScrollToItem(0)
                    LibraryPage.MOVIES -> movies.animateScrollToItem(0)
                    LibraryPage.SHOWS -> shows.animateScrollToItem(0)
                    LibraryPage.SETTINGS -> Unit
                }
            } else changePage(next)
        }
        val key = remember(state.revision) { savedKey() }
        val resume: (Film) -> Long = remember(state.revision) { { resumeAt(it) } }
        val duration: (Film) -> Long = remember(state.revision) { { durationOf(it) } }
        val watched: (Film) -> Boolean = remember(state.revision) { { isWatched(it) } }
        val colors = MaterialTheme.colorScheme
        Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(targetState = details.lastOrNull(), label = "Media details",
                    transitionSpec = { fadeIn(tween(210)) togetherWith fadeOut(tween(130)) }) { detail ->
                    if (detail != null) {
                        ComposeCinemaDetails(detail.film, artwork, tmdb, key, resume, duration, watched,
                            onPlay = play, onBack = { back() }, seriesTitle = detail.series,
                            episodes = detail.episodes, onEpisode = { openDetail(it) })
                    } else Row(Modifier.fillMaxSize()) {
                        if (useRail && !state.search) {
                            Column(Modifier.width(88.dp).fillMaxHeight().background(colors.surface)
                                .padding(vertical = 12.dp).selectableGroup()) {
                                LibraryPage.entries.forEach { tab ->
                                    Destination(tab, state.page == tab, Modifier.fillMaxWidth()) { onDestination(tab) }
                                }
                            }
                            VerticalDivider(color = colors.outlineVariant)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            AnimatedContent(
                                targetState = navState,
                                modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                                label = "Directional library navigation",
                                transitionSpec = {
                                    val sign = targetState.page.ordinal.compareTo(initialState.page.ordinal) * directionMode
                                    val distance = slideDistance * sign
                                    val timing = SignatureTiming.ScreenMillis
                                    (slideInHorizontally(tween(timing)) { distance } + fadeIn(tween(timing))) togetherWith
                                        (slideOutHorizontally(tween(timing)) { -distance } + fadeOut(tween(170)))
                                },
                            ) { route ->
                                Column(Modifier.fillMaxSize()) {
                                    if (route.page != LibraryPage.SETTINGS || route.search) {
                                        if (route.search) {
                                            CinemaSearchField(state.query, { value -> model.transform { it.copy(query = value) } },
                                                ::closeSearch, Modifier.fillMaxWidth())
                                        } else TopBar(route.page, brandInFlight,
                                            { bucket, word -> brandBounds = bucket to word },
                                            onRefresh = refresh, onSearch = { model.transform { it.copy(search = true) } })
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        destinationState.SaveableStateProvider(if (route.search) "search" else route.page.name) {
                                            when {
                                                route.search -> CinemaBrowse(state.films, null, state.query, artwork, tmdb, key,
                                                    resume, duration, watched, ::openDetail, state = search)
                                                route.page == LibraryPage.SETTINGS -> ComposeCinemaSettings(themePreference, state.folder, state.message,
                                                    state.films.count { !it.episode }, state.films.count { it.episode },
                                                    key, tmdb, setAppearance, choose, refresh) { next ->
                                                        saveKey(next)
                                                        model.transform { it.copy(revision = it.revision + 1) }
                                                    }
                                                else -> LibraryRefresh(state.folder != null, state.scanning, refresh) {
                                                    if (route.page == LibraryPage.HOME) CinemaHome(state.films, state.scanning, state.message,
                                                        artwork, tmdb, key, resume, duration, watched, choose, play,
                                                        onDetails = { openDetail(it) }, state = home)
                                                    else Column(Modifier.fillMaxSize()) {
                                                        if (state.message.startsWith("Could not")) {
                                                            Text(state.message, Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                                                                color = colors.error, style = MaterialTheme.typography.bodyMedium)
                                                        }
                                                        CinemaBrowse(state.films, route.page == LibraryPage.MOVIES, "", artwork, tmdb, key,
                                                            resume, duration, watched, ::openDetail,
                                                            state = if (route.page == LibraryPage.MOVIES) movies else shows, showHeading = false)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (!useRail && !state.search) {
                                Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                                    // Keep the dock measured while the splash overlays it. This also keeps
                                    // its reservation constant, so the last library row is never obscured.
                                    PopcornFloatingDock(state.page, onDestination, Modifier.widthIn(max = 520.dp).fillMaxWidth())
                                }
                            }
                        }
                    }
                }
                if (brandInFlight) PopcornLaunchMotion(brandBounds, { brandInFlight = false }, Modifier.matchParentSize())
            }
        }
    }
}

@Composable
private fun TopBar(
    page: LibraryPage, brandHidden: Boolean, onBrandBounds: (Rect, Rect) -> Unit,
    onRefresh: () -> Unit, onSearch: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (page == LibraryPage.HOME) {
            Box(Modifier.weight(1f)) { PopcornBrandHeader(onBounds = onBrandBounds, hidden = brandHidden) }
        } else {
            Text(page.title, Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.cinema_refresh), "Refresh library", Modifier.size(22.dp))
        }
        IconButton(onClick = onSearch, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.cinema_search), "Search", Modifier.size(24.dp))
        }
    }
}

@Composable
private fun Destination(page: LibraryPage, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val fill by animateFloatAsState(if (selected) 1f else 0f, spring(stiffness = 420f, dampingRatio = .88f), label = "Selection")
    Column(modifier.heightIn(min = 64.dp)
        .selectable(selected = selected, onClick = onClick, role = Role.Tab)
        .semantics { contentDescription = "${page.title} tab" }
        .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.width(46.dp).height(28.dp).clip(RoundedCornerShape(10.dp))
            .background(color.primary.copy(alpha = .12f * fill)), contentAlignment = Alignment.Center) {
            Icon(painterResource(if (selected) page.selected else page.icon), null, Modifier.size(23.dp),
                tint = if (selected) color.onPrimaryContainer else color.onSurfaceVariant)
        }
        Text(page.title, style = MaterialTheme.typography.labelMedium,
            color = if (selected) color.onSurface else color.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LibraryRefresh(available: Boolean, scanning: Boolean, refresh: () -> Unit, content: @Composable () -> Unit) {
    if (available) PopcornRefreshLayout(scanning, refresh, Modifier.fillMaxSize(), content)
    else content()
}
