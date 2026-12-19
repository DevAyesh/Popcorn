package io.github.devayesh.popcorn

import android.content.Context
import android.net.Uri
import android.os.Parcelable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.lang.ref.WeakReference
import java.util.Locale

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

internal class LibraryScreen(
    private val context: Context,
    private val ui: PopcornUi,
    initialPage: LibraryPage,
    startQuery: String,
    private val appearance: String,
    private val choose: () -> Unit,
    private val refresh: () -> Unit,
    private val setAppearance: (String) -> Unit,
    private val resumeAt: (Film) -> Long,
    private val durationOf: (Film) -> Long,
    private val isWatched: (Film) -> Boolean,
    private val play: (Film) -> Unit,
    private val artwork: VideoArtwork,
    private val tmdb: TmdbClient,
    private val savedKey: () -> String?,
    private val saveKey: (String?) -> Unit,
) {
    var page = initialPage
        private set
    var query = startQuery
        private set
    private var films = emptyList<Film>()
    private var message = ""
    private var canChoose = true
    private var sortRecent = false
    private var searching = startQuery.isNotBlank()
    private var detailsLevel = 0
    private val detailsStack = ArrayDeque<View>()
    private val locations = mutableMapOf<LibraryPage, Parcelable>()
    private val colors = ui.palette
    private val dp = ui.dp
    private val widthDp = context.resources.configuration.screenWidthDp
    private val rail = widthDp >= 720
    private val spanCount = ((widthDp - if (rail) 92 else 0) /
        if (context.resources.configuration.fontScale >= 1.3f) 165 else 128).coerceIn(2, 7)
    val view = FrameLayout(context).apply { setBackgroundColor(colors.background) }
    private val shell = if (rail) ui.row().apply { gravity = Gravity.TOP } else ui.column()
    private val body = ui.column()
    private val header = ui.row().apply { setPadding(dp(16), dp(6), dp(8), dp(6)) }
    private val navigation = if (rail) ui.column() else ui.row()
    private val status = ui.label("", 13, colors.secondaryText)
    private val grid = RecyclerView(context)
    private val cards = Cards()
    private val settings = CinemaSettings(context, ui, appearance, setAppearance, choose, refresh, tmdb, savedKey, saveKey)
    private val search = EditText(context).apply {
        hint = "Search your library"
        setSingleLine(true)
        setText(startQuery)
        textSize = 16f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setTextColor(colors.primaryText)
        setHintTextColor(colors.secondaryText)
        setPadding(dp(12), 0, dp(12), 0)
        background = ui.surface(colors.surface, 10, colors.border)
        doAfterTextChanged {
            query = it.toString()
            render(reset = true)
        }
    }
    private val searchBar = ui.row().apply {
        setPadding(dp(16), 0, dp(8), dp(8))
        addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(ui.iconButton(R.drawable.cinema_close, "Clear search") {
            if (query.isNotEmpty()) search.text.clear() else closeSearch()
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    init {
        shell.setBackgroundColor(colors.background)
        body.isFocusableInTouchMode = true
        navigation.setBackgroundColor(colors.surface)
        view.addView(shell, FrameLayout.LayoutParams(-1, -1))
        if (rail) {
            shell.addView(navigation, LinearLayout.LayoutParams(dp(92), -1))
            shell.addView(body, LinearLayout.LayoutParams(0, -1, 1f))
        } else body.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        if (!rail) shell.addView(body)
        body.addView(header, LinearLayout.LayoutParams(-1, -2))
        body.addView(searchBar, LinearLayout.LayoutParams(-1, -2))
        body.addView(status, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), 0, dp(16), dp(8))
        })
        ViewCompat.setAccessibilityLiveRegion(status, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        grid.setPadding(dp(12), 0, dp(12), dp(12))
        grid.clipToPadding = false
        grid.layoutManager = GridLayoutManager(context, spanCount).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (cards.items.getOrNull(position) is Entry.Poster) 1 else spanCount
            }
        }
        grid.adapter = cards
        body.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(settings.view, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!rail) {
            shell.addView(ui.divider(), LinearLayout.LayoutParams(-1, dp(1)))
            shell.addView(navigation, LinearLayout.LayoutParams(-1, -2))
        }
        renderPage()
    }

    fun back(): Boolean {
        if (detailsLevel > 0) { closeDetails(); return true }
        if (searching) { closeSearch(); return true }
        if (page != LibraryPage.HOME) { open(LibraryPage.HOME); return true }
        return false
    }

    fun update(films: List<Film>, message: String, canChoose: Boolean = true, folderName: String? = null) {
        this.films = films
        this.message = message
        this.canChoose = canChoose
        settings.updateFolder(message, folderName)
        render()
    }

    fun updateResume() = render()

    private fun open(next: LibraryPage) {
        if (page == next) return
        grid.layoutManager?.onSaveInstanceState()?.let { locations[page] = it }
        val direction = if (next.ordinal > page.ordinal) 1 else -1
        page = next
        if (next == LibraryPage.SETTINGS) hideKeyboard()
        renderPage()
        locations[next]?.let { grid.layoutManager?.onRestoreInstanceState(it) }
            ?: grid.scrollToPosition(0)
        ui.slidePage(if (next == LibraryPage.SETTINGS) settings.view else grid, direction)
    }

    private fun showSearch() {
        searching = true
        searchBar.visibility = View.VISIBLE
        ui.enter(searchBar, dy = dp(6), duration = 180)
        search.requestFocus()
        search.post { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    private fun closeSearch() {
        hideKeyboard()
        searching = false
        searchBar.visibility = View.GONE
        search.text.clear()
        render(reset = true)
    }

    private fun renderPage() {
        header.removeAllViews()
        if (page == LibraryPage.HOME) {
            header.addView(ImageView(context).apply {
                setImageResource(R.drawable.popcorn_logo)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(31), dp(31)).apply { marginEnd = dp(8) })
        }
        header.addView(ui.label(if (page == LibraryPage.HOME) "Popcorn" else page.title, 27, heading = true),
            LinearLayout.LayoutParams(0, -2, 1f))
        if (page != LibraryPage.SETTINGS) header.addView(ui.iconButton(R.drawable.cinema_search, "Search", ::showSearch),
            LinearLayout.LayoutParams(dp(48), dp(48)))
        if (page == LibraryPage.MOVIES || page == LibraryPage.SHOWS) {
            val sort = ui.iconButton(R.drawable.cinema_sort, "Sort") {}
            sort.setOnClickListener {
                PopupMenu(context, sort).apply {
                    menu.add(0, 1, 0, "Title A–Z")
                    menu.add(0, 2, 1, "Recently modified")
                    setOnMenuItemClickListener {
                        sortRecent = it.itemId == 2
                        render(reset = true)
                        true
                    }
                    show()
                }
            }
            header.addView(sort, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        navigation.removeAllViews()
        for (tab in LibraryPage.entries) {
            val button = ui.selectedTab(tab.title, tab.icon, tab.selected, tab == page) { open(tab) }
            navigation.addView(button, if (rail) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        }
        val onSettings = page == LibraryPage.SETTINGS
        header.visibility = if (onSettings) View.GONE else View.VISIBLE
        searchBar.visibility = if (searching && !onSettings) View.VISIBLE else View.GONE
        grid.visibility = if (onSettings) View.GONE else View.VISIBLE
        settings.view.visibility = if (onSettings) View.VISIBLE else View.GONE
        render()
    }

    private fun render(reset: Boolean = false) {
        status.text = message
        status.visibility = if (message.isBlank() || page == LibraryPage.SETTINGS) View.GONE else View.VISIBLE
        if (page == LibraryPage.SETTINGS) return
        val term = query.trim()
        val visible = films.filter {
            (term.isBlank() || it.title.contains(term, ignoreCase = true)) && when (page) {
                LibraryPage.MOVIES -> !it.episode
                LibraryPage.SHOWS -> it.episode
                else -> true
            }
        }
        cards.setItems(buildList {
            if (visible.isEmpty()) {
                val title = when {
                    !canChoose -> "Scanning your media"
                    term.isNotEmpty() -> "No matching titles"
                    page == LibraryPage.SHOWS && films.isNotEmpty() -> "No episodes found"
                    page == LibraryPage.MOVIES && films.isNotEmpty() -> "No movies found"
                    else -> "Your library is empty"
                }
                add(Entry.Empty(title, canChoose && term.isBlank() && films.isEmpty(), !canChoose))
            } else if (page == LibraryPage.HOME && term.isBlank()) {
                val recent = visible.sortedByDescending { it.modified }
                val featured = recent.first()
                val resume = visible.filter { resumeAt(it) > 0 && !isWatched(it) }.take(12)
                add(Entry.Hero(featured))
                if (resume.isNotEmpty()) add(Entry.Resume(resume))
                val rest = recent.filter { it != featured && it !in resume }
                if (rest.isNotEmpty()) {
                    add(Entry.Header(if (rest.any { it.modified > 0 }) "Recently modified" else "Your library"))
                    rest.forEach { add(Entry.Poster(it)) }
                }
            } else {
                val ordered = if (sortRecent) visible.sortedByDescending { it.modified }
                    else visible.sortedBy { it.title.lowercase(Locale.ROOT) }
                if (term.isNotBlank()) add(Entry.Header("Search results"))
                if (page == LibraryPage.SHOWS && term.isBlank()) {
                    val groups = LibraryRules.groupEpisodes(ordered, nameOf = Film::name)
                    for (series in groups.series) {
                        val episodes = series.seasons.flatMap { it.episodes }
                        val film = episodes.firstOrNull() ?: continue
                        add(Entry.Poster(film, series.title, episodes))
                    }
                    groups.ungrouped.forEach { add(Entry.Poster(it)) }
                } else ordered.forEach { add(Entry.Poster(it)) }
            }
        })
        if (reset) grid.scrollToPosition(0)
    }

    private fun openDetails(film: Film, series: String? = null, episodes: List<Film> = emptyList()) {
        hideKeyboard()
        if (detailsLevel > 0) detailsStack.last().visibility = View.GONE
        val details = CinemaDetails(context, ui, film, artwork, tmdb, savedKey, resumeAt, play,
            ::closeDetails, episodes = episodes, seriesTitle = series,
            openEpisode = { openDetails(it) }, durationOf = durationOf, isWatched = isWatched).view
        detailsLevel++
        detailsStack.addLast(details)
        shell.visibility = View.GONE
        view.addView(details, FrameLayout.LayoutParams(-1, -1))
        ui.enter(details)
    }

    private fun closeDetails() {
        if (detailsLevel == 0) return
        view.removeView(detailsStack.removeLast())
        detailsLevel--
        if (detailsLevel == 0) shell.visibility = View.VISIBLE
        else detailsStack.last().visibility = View.VISIBLE
    }

    private fun <V : View> bindMetadata(view: V, film: Film, apply: V.(TmdbClient.Metadata) -> Unit) {
        val key = savedKey() ?: return
        val target = WeakReference(view)
        view.post {
            if (view.isAttachedToWindow && savedKey() == key) tmdb.find(film, key) { result ->
                if (savedKey() == key) result.value?.let { data ->
                    target.get()?.takeIf { it.isAttachedToWindow }?.let { apply(it, data) }
                }
            }
        }
    }

    private fun onlineArt(image: ImageView, film: Film, wide: Boolean, showEpisodePoster: Boolean = true) =
        bindMetadata(image, film) { data ->
            (if (wide) data.backdrop else data.poster.takeIf { !film.episode || showEpisodePoster })?.let { preview ->
                setImageBitmap(preview)
                if (ui.motionEnabled()) {
                    alpha = .45f
                    animate().alpha(1f).setDuration(190).start()
                }
            }
        }

    private fun card(item: Entry.Poster, wide: Boolean = false) = ui.motionCard().apply {
        val film = item.film
        val kind = if (item.series != null) "TV series" else if (film.episode) "Episode" else "Movie"
        val caption = item.series ?: film.title
        val resume = resumeAt(film)
        val duration = durationOf(film)
        val watched = isWatched(film)
        val left = if (duration > resume && resume > 0) "${((duration - resume + 59_999) / 60_000)} min left" else null
        val position = if (resume > 0) timeLabel(resume) else null
        val baseLabel = listOfNotNull(caption, kind, if (watched) "Watched" else if (resume > 0) "Resume" else null).joinToString(", ")
        contentDescription = baseLabel
        isFocusable = true
        foreground = ui.ripple(10)
        val image = ui.cardArtwork(caption, kind, wide, { artwork.bind(it, film.uri) },
            { onlineArt(it, film, wide) })
        image.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(image, LinearLayout.LayoutParams(-1, -2))
        if (duration > 0 && resume > 0 && !watched) addView(ui.progress(resume.toFloat() / duration), LinearLayout.LayoutParams(-1, dp(4)))
        val text = ui.column().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setPadding(0, dp(6), 0, dp(6))
        }
        text.addView(ui.label(caption, 16, heading = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val metadata = ui.label("", 13, colors.secondaryText)
        val secondary = when {
            item.series != null -> "${item.episodes.size} episode${if (item.episodes.size == 1) "" else "s"}"
            watched -> "Watched"
            left != null -> left
            position != null -> "Resume at $position"
            else -> kind
        }
        metadata.text = secondary
        text.addView(metadata)
        addView(text)
        if (item.series == null) bindMetadata(this, film) { result ->
            val rating = result.rating?.let(TmdbQuery::scoreLabel)
            metadata.text = listOfNotNull(result.year.takeIf { it.isNotBlank() }, rating,
                secondary.takeIf { it != kind }).joinToString("  ·  ").ifBlank { secondary }
            if (rating != null) contentDescription = "$baseLabel, $rating"
        }
        setOnClickListener {
            if (wide) play(film) else openDetails(film, item.series, item.episodes)
        }
    }

    private fun timeLabel(ms: Long): String {
        val seconds = ms / 1000
        return if (seconds >= 3600) String.format(Locale.getDefault(), "%d:%02d:%02d",
            seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
    }

    private fun hero(film: Film) = ui.column().apply {
        addView(ui.artwork(film.title, "FEATURED", true, { artwork.bind(it, film.uri) },
            { onlineArt(it, film, true) }), LinearLayout.LayoutParams(-1, dp(if (rail) 290 else 196)))
        addView(ui.label(film.title, 34, heading = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val caption = ui.label(if (film.episode) "TV episode" else "Movie", 14, colors.secondaryText)
        addView(caption)
        bindMetadata(caption, film) { data ->
            text = listOfNotNull(data.year.takeIf(String::isNotBlank), data.rating?.let(TmdbQuery::scoreLabel),
                data.genres.take(2).joinToString(" / ").takeIf(String::isNotBlank)).joinToString("  ·  ")
                .ifBlank { if (film.episode) "TV episode" else "Movie" }
        }
        val resume = resumeAt(film)
        val duration = durationOf(film)
        if (duration > 0 && resume > 0) addView(ui.progress(resume.toFloat() / duration), LinearLayout.LayoutParams(-1, dp(5)))
        addView(ui.row().apply {
            addView(ui.button(if (resume > 0) "Resume" else "Play", primary = true) { play(film) }.apply {
                val symbol = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.cinema_play)?.mutate()
                symbol?.setTint(colors.onAccent)
                symbol?.setBounds(0, 0, dp(18), dp(18))
                setCompoundDrawablesRelative(symbol, null, null, null)
                compoundDrawablePadding = dp(6)
            })
            addView(ui.button("Details") { openDetails(film) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private sealed interface Entry {
        data class Header(val title: String) : Entry
        data class Hero(val film: Film) : Entry
        data class Resume(val films: List<Film>) : Entry
        data class Poster(val film: Film, val series: String? = null, val episodes: List<Film> = emptyList()) : Entry
        data class Empty(val title: String, val canChoose: Boolean, val scanning: Boolean) : Entry
    }

    private inner class Holder(val box: LinearLayout) : RecyclerView.ViewHolder(box)
    private inner class Cards : RecyclerView.Adapter<Holder>() {
        var items = emptyList<Entry>()
            private set
        fun setItems(next: List<Entry>) {
            items = next
            notifyDataSetChanged()
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(ui.column().apply { layoutParams = RecyclerView.LayoutParams(-1, -2) })

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.box) {
            removeAllViews()
            setPadding(dp(4), dp(8), dp(4), dp(8))
            when (val item = items[position]) {
                is Entry.Header -> addView(ui.label(item.title, 22, heading = true).apply {
                    ViewCompat.setAccessibilityHeading(this, true)
                })
                is Entry.Poster -> addView(card(item))
                is Entry.Hero -> addView(hero(item.film))
                is Entry.Resume -> {
                    addView(ui.label("Continue watching", 22, heading = true).apply {
                        ViewCompat.setAccessibilityHeading(this, true)
                    })
                    addView(android.widget.HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(ui.row().apply {
                            for (film in item.films) addView(card(Entry.Poster(film), true),
                                LinearLayout.LayoutParams(dp(176), -2).apply { marginEnd = dp(12) })
                        })
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                }
                is Entry.Empty -> addView(ui.column().apply {
                    setPadding(dp(12), dp(32), dp(12), dp(24))
                    addView(ui.icon(if (item.scanning) R.drawable.cinema_refresh else R.drawable.cinema_folder,
                        colors.accentText), LinearLayout.LayoutParams(dp(30), dp(30)))
                    addView(ui.label(item.title, 27, heading = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                    addView(ui.label(when {
                        item.scanning -> "Looking for movies and TV episodes on this device."
                        item.canChoose -> "Choose a folder to build your own library. Videos stay on this device."
                        query.isNotBlank() -> "Try another title or clear your search."
                        else -> "Videos of this type will appear here when found."
                    }, 15, colors.secondaryText))
                    if (item.canChoose) addView(ui.button("Choose folder", primary = true, action = choose),
                        LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
                })
            }
        }
    }
}
