package io.github.devayesh.popcorn

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.core.view.GravityCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

internal data class Film(val uri: Uri, val name: String, val modified: Long = 0) {
    val title = LibraryRules.title(name)
    val episode = LibraryRules.isEpisode(name)
}

internal enum class LibraryPage(val title: String, val dockTitle: String, val icon: Int) {
    HOME("Home", "Home", R.drawable.nav_home),
    MOVIES("Movies", "Movies", R.drawable.nav_movies),
    SHOWS("TV Shows", "Shows", R.drawable.nav_shows),
    SETTINGS("Settings", "Settings", R.drawable.nav_settings)
}

internal class LibraryScreen(
    private val context: Context,
    private val ui: PopcornUi,
    initialPage: LibraryPage,
    startQuery: String,
    private val choose: () -> Unit,
    private val refresh: () -> Unit,
    private val switchTheme: () -> Unit,
    private val resumeAt: (Film) -> Long,
    private val play: (Film) -> Unit,
    private val artwork: VideoArtwork,
    private val tmdb: TmdbClient,
    private val savedKey: () -> String?,
    private val saveKey: (String?) -> Unit,
) {
    private val colors = ui.palette
    private val dp = ui.dp
    private val content = ui.column()
    private val dock = ui.row().apply {
        background = ui.glass(30, dense = true)
        setPadding(dp(6), dp(4), dp(6), dp(4))
        elevation = dp(8).toFloat()
    }
    val view = DrawerLayout(context)
    private val sections = ui.column().apply {
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }
    var page = initialPage
        private set
    var query = startQuery
        private set
    private var films = emptyList<Film>()
    private var resume = emptyList<Film>()
    private var message = ""
    private var canChoose = true
    private val grid = RecyclerView(context)
    private val settings = ScrollView(context).apply { isFillViewport = true }
    private val status = ui.label("", 14, colors.smoke)
    private val settingsStatus = ui.label("", 14, colors.smoke)
    private val cards = Cards()
    private val spanCount = (context.resources.configuration.screenWidthDp / 150).coerceIn(2, 6)
    private val search = EditText(context).apply {
        hint = "Search your library"
        setSingleLine(true)
        setText(startQuery)
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setTextColor(colors.kernel)
        setHintTextColor(colors.smoke)
        setPadding(dp(16), 0, dp(16), 0)
        minHeight = dp(48)
        background = ui.glass(24, dense = true)
        doAfterTextChanged {
            query = it.toString()
            render(resetScroll = true)
        }
    }

    init {
        content.isFocusableInTouchMode = true
        content.addView(ui.row().apply {
            addView(FrameLayout(context).apply {
                contentDescription = "Open menu"
                background = ui.glass(24)
                isFocusable = true
                setOnClickListener { view.openDrawer(GravityCompat.START) }
                addView(ui.icon(R.drawable.nav_menu), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) })
            setPadding(dp(16), dp(6), dp(16), dp(6))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.popcorn_logo)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(ui.label("Popcorn", 29, heading = true), LinearLayout.LayoutParams(0, -2, 1f))

        })
        content.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply {
            setMargins(dp(16), 0, dp(16), dp(8))
        })
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(18), 0, dp(18), dp(8))
        })
        ViewCompat.setAccessibilityLiveRegion(status, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        grid.setPadding(dp(10), dp(2), dp(10), dp(88))
        grid.clipToPadding = false
        grid.layoutManager = GridLayoutManager(context, spanCount).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (cards.items[position] is Entry.Poster) 1 else spanCount
            }
        }
        grid.adapter = cards
        content.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        settings.setPadding(0, 0, 0, dp(88))
        settings.clipToPadding = false
        settings.addView(settingsContent())
        content.addView(settings, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(FrameLayout(context).apply {
            background = ui.ambient()
            addView(content, FrameLayout.LayoutParams(-1, -1))
            val dockWidth = dp((context.resources.configuration.screenWidthDp - 28).coerceIn(260, 520))
            addView(dock, FrameLayout.LayoutParams(dockWidth, dp(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dp(12) })
        }, DrawerLayout.LayoutParams(-1, -1))
        view.addView(ScrollView(context).apply {
            background = ui.glass(0, dense = true)
            isFillViewport = true
            addView(sections)
        },
            DrawerLayout.LayoutParams(dp(minOf(300, (context.resources.configuration.screenWidthDp - 52).coerceAtLeast(200))),
                -1, GravityCompat.START))
        view.setDrawerTitle(GravityCompat.START, "Popcorn navigation")
        content.requestFocus()
        renderPage()
    }

    fun back(): Boolean {
        if (view.isDrawerVisible(GravityCompat.START)) {
            view.closeDrawer(GravityCompat.START)
            return true
        }
        if (page != LibraryPage.HOME) {
            open(LibraryPage.HOME)
            return true
        }
        if (query.isNotEmpty()) {
            search.text.clear()
            return true
        }
        return false
    }

    fun update(films: List<Film>, message: String, canChoose: Boolean = true) {
        this.films = films
        this.message = message
        this.canChoose = canChoose
        updateResume()
    }

    fun updateResume() {
        resume = films.map { it to resumeAt(it) }.filter { it.second > 0 }.take(12).map { it.first }
        render()
    }

    private fun open(next: LibraryPage) {
        view.closeDrawer(GravityCompat.START)
        if (next == page) return
        page = next
        search.clearFocus()
        content.requestFocus()
        renderPage()
    }

    private fun renderPage() {
        dock.removeAllViews()
        sections.removeAllViews()
        sections.addView(ui.row().apply {
            addView(ImageView(context).apply { setImageResource(R.drawable.popcorn_logo) },
                LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(ui.label("Popcorn", 27, heading = true))
        })
        sections.addView(ui.label("YOUR LIBRARY", 12, colors.smoke, heading = true), space())
        for (tab in LibraryPage.entries) {
            dock.addView(ui.dockTab(tab.title, tab.dockTitle, tab.icon, tab == page) { open(tab) },
                LinearLayout.LayoutParams(0, dp(50), if (tab == page) 1.65f else 1f).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                })
            sections.addView(ui.button(tab.title, active = tab == page) { open(tab) }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(16), 0, dp(12), 0)
            }, space())
        }
        val onSettings = page == LibraryPage.SETTINGS
        search.visibility = if (onSettings) View.GONE else View.VISIBLE
        status.visibility = if (onSettings) View.GONE else View.VISIBLE
        grid.visibility = if (onSettings) View.GONE else View.VISIBLE
        settings.visibility = if (onSettings) View.VISIBLE else View.GONE
        render(resetScroll = true)
    }

    private fun render(resetScroll: Boolean = false) {
        status.text = message
        status.visibility = if (page == LibraryPage.SETTINGS || message.isBlank()) View.GONE else View.VISIBLE
        settingsStatus.text = message
        if (page == LibraryPage.SETTINGS) return
        val term = query.trim()
        val items = buildList<Entry> {
            val visible = films.filter {
                (term.isEmpty() || it.title.contains(term, ignoreCase = true)) &&
                    when (page) {
                        LibraryPage.MOVIES -> !it.episode
                        LibraryPage.SHOWS -> it.episode
                        else -> true
                    }
            }
            if (visible.isEmpty()) {
                val title = when {
                    term.isNotEmpty() -> "No matching titles"
                    films.isNotEmpty() && page == LibraryPage.SHOWS -> "No episodes found"
                    films.isNotEmpty() -> "No movies found"
                    else -> "Your library is empty"
                }
                add(Entry.Empty(title, canChoose && films.isEmpty() && term.isEmpty()))
            } else if (page == LibraryPage.HOME && term.isEmpty()) {
                val recent = visible.sortedByDescending { it.modified }
                add(Entry.Hero(recent.first()))
                if (resume.isNotEmpty()) add(Entry.Resume(resume))
                add(Entry.Header(if (recent.any { it.modified > 0 }) "Recently modified" else "Your library"))
                addAll(recent.map { Entry.Poster(it) })
            } else {
                add(Entry.Header(if (term.isNotEmpty()) "Search results" else page.title))
                addAll(visible.map { Entry.Poster(it) })
            }
        }
        cards.setItems(items)
        if (resetScroll) grid.scrollToPosition(0)
    }

    private fun settingsContent() = ui.column().apply {
        setPadding(dp(16), dp(4), dp(16), dp(18))
        addView(ui.label("Settings", 33, heading = true))
        addView(ui.panel().apply {
            addView(ui.label("Appearance", 23, heading = true))
            addView(ui.label("Film noir  ·  " + if (colors == PopcornTokens.dark) "Dark" else "Light", 15, colors.smoke))
            addView(ui.button(if (colors == PopcornTokens.dark) "Switch to Light" else "Switch to Dark") { switchTheme() })
        }, space())
        addView(ui.panel().apply {
            addView(ui.label("Media folder", 23, heading = true))
            addView(settingsStatus)
            addView(ui.button("Choose folder", primary = true, action = choose), space())
            addView(ui.button("Refresh library", action = refresh), space())
        }, space())
        addView(tmdbSettings(), space())
        addView(ui.label("Video files stay on this device.", 14, colors.smoke), space())
    }

    private fun space() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    private fun subtitle(film: Film) = if (film.episode) "Episode" else "Movie"
    private fun progress(film: Film) = (resumeAt(film) / 1_000).takeIf { it > 0 }?.let {
        val minutes = it / 60
        val seconds = (it % 60).toString().padStart(2, '0')
        "$minutes:$seconds"
    }

    private fun art(film: Film, sub: String, wide: Boolean) =
        ui.artwork(film.title, sub, wide, loadPreview = { artwork.bind(it, film.uri) },
            loadPoster = { image ->
                val key = savedKey()
                if (key != null) {
                    val target = java.lang.ref.WeakReference(image)
                    image.post {
                        if (image.isAttachedToWindow && savedKey() == key) tmdb.find(film, key) { result ->
                            if (savedKey() == key) result.value?.poster?.let { target.get()?.setImageBitmap(it) }
                        }
                    }
                }
            })

    private fun tmdbSettings() = ui.panel().apply {
        addView(ui.label("TMDB", 23, heading = true))
        addView(ui.label("Optional posters and details. With a saved key, Popcorn automatically sends titles and years as you browse. It never uploads videos.",
            14, colors.smoke), space())
        val state = ui.label(if (savedKey() != null) "A key is saved." else "No key is saved.", 14, colors.smoke)
        val input = EditText(context).apply {
            hint = "API key or read access token"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(colors.kernel)
            setHintTextColor(colors.smoke)
            textSize = 15f
            setPadding(dp(14), 0, dp(14), 0)
            minHeight = dp(48)
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            background = ui.glass(12, dense = true)
        }
        fun note(text: String, error: Boolean = false) {
            state.text = text
            state.setTextColor(if (error) colors.danger else colors.smoke)
        }
        addView(input, space())
        addView(state, space())
        addView(ui.row().apply {
            val testButton = ui.button("Test key") {}
            val saveButton = ui.button("Save key", primary = true) {}
            val clearButton = ui.button("Remove") {}
            fun busy(value: Boolean) {
                testButton.isEnabled = !value
                saveButton.isEnabled = !value
                clearButton.isEnabled = !value
                input.isEnabled = !value
            }
            fun runTest(persist: Boolean) {
                val raw = input.text.toString()
                val key = if (raw.isBlank() && !persist) savedKey() else TmdbQuery.key(raw)
                if (key == null) {
                    note("Paste a valid TMDB API key or read access token.", true)
                    return
                }
                busy(true)
                note("Testing key…")
                tmdb.test(key) { response ->
                    busy(false)
                    if (response.value == true && persist) {
                        saveKey(key)
                        input.text.clear()
                        note("Key verified and saved on this device.")
                    } else note(response.note.orEmpty(), response.value != true)
                }
            }
            testButton.setOnClickListener { runTest(false) }
            saveButton.setOnClickListener { runTest(true) }
            clearButton.setOnClickListener {
                saveKey(null)
                input.text.clear()
                note("Key removed.")
            }
            for (button in listOf(testButton, saveButton, clearButton)) {
                addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
            }
        }, space())
        addView(ui.label("This product uses the TMDB API but is not endorsed or certified by TMDB.", 13, colors.smoke), space())
    }

    private fun details(film: Film) {
        val panel = ui.column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(12))
            addView(art(film, subtitle(film).uppercase(), true), LinearLayout.LayoutParams(-1, dp(148)))
            addView(ui.label(film.name, 14, colors.smoke), space())
            progress(film)?.let { addView(ui.label("Resume at $it", 15), space()) }
        }
        val scroll = ScrollView(context).apply { addView(panel) }
        val dialog = AlertDialog.Builder(context).setTitle(film.title)
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (resumeAt(film) > 0) "Resume" else "Play") { _, _ -> play(film) }
            .create()
        val key = savedKey()
        if (key != null) {
            val details = ui.column()
            panel.addView(details, space())
            fun load() {
                details.removeAllViews()
                details.addView(ui.label("Loading TMDB details…", 14, colors.smoke))
                tmdb.find(film, key) { response ->
                    if (!dialog.isShowing || savedKey() != key) return@find
                    details.removeAllViews()
                    val data = response.value
                    if (data == null) {
                        details.addView(ui.label(response.note.orEmpty(), 14, colors.smoke))
                        if (response.note?.startsWith("Still loading") == true) {
                            details.addView(ui.button("Retry", action = ::load), space())
                        }
                    } else {
                        data.poster?.let { bitmap ->
                            details.addView(ImageView(context).apply {
                                setImageBitmap(bitmap)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                contentDescription = "TMDB poster"
                            }, LinearLayout.LayoutParams(-1, dp(220)))
                        }
                        details.addView(ui.label(listOfNotNull(data.title, data.year.takeIf(String::isNotEmpty),
                            data.rating.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.getDefault(), "★ %.1f", it) })
                            .joinToString("  ·  "), 19, heading = true))
                        if (data.description.isNotBlank()) details.addView(ui.label(data.description, 15), space())
                        details.addView(ui.label("Metadata provided by TMDB", 13, colors.smoke), space())
                    }
                }
            }
            dialog.setOnShowListener { load() }
        }
        dialog.show()
    }

    private fun poster(film: Film, wide: Boolean = false) = ui.column().apply {
        isFocusable = true
        isClickable = true
        foreground = ui.ripple(10)
        addView(art(film, "", false), LinearLayout.LayoutParams(-1, dp(if (wide) 108 else 212)))
        addView(ui.label(subtitle(film) + (progress(film)?.let { "  ·  Resume $it" } ?: ""), 13, colors.smoke).apply {
            setPadding(dp(2), dp(4), dp(2), dp(4))
        })
        setOnClickListener { details(film) }
    }

    private sealed interface Entry {
        data class Header(val title: String) : Entry
        data class Hero(val film: Film) : Entry
        data class Resume(val films: List<Film>) : Entry
        data class Poster(val film: Film) : Entry
        data class Empty(val title: String, val showChoose: Boolean) : Entry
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
            Holder(ui.column().apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                setPadding(dp(6), dp(5), dp(6), dp(7))
            })

        override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.box) {
            removeAllViews()
            when (val item = items[position]) {
                is Entry.Header -> addView(ui.label(item.title, 25, heading = true).apply {
                    ViewCompat.setAccessibilityHeading(this, true)
                })
                is Entry.Hero -> {
                    addView(art(item.film, "FEATURED  ·  " + subtitle(item.film).uppercase(), true),
                        LinearLayout.LayoutParams(-1, dp(218)))
                    addView(ui.row().apply {
                        gravity = Gravity.START
                        val caption = if (resumeAt(item.film) > 0) "Resume" else "Play"
                        addView(ui.button("▶  $caption", primary = true) { play(item.film) })
                        addView(ui.button("Details") { details(item.film) },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                    }, space())
                }
                is Entry.Resume -> {
                    addView(ui.label("Continue watching", 25, heading = true).apply {
                        ViewCompat.setAccessibilityHeading(this, true)
                    })
                    addView(android.widget.HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(ui.row().apply {
                            for (film in item.films) addView(poster(film, wide = true),
                                LinearLayout.LayoutParams(dp(168), -2).apply { marginEnd = dp(10) })
                        })
                    })
                }
                is Entry.Poster -> addView(poster(item.film))
                is Entry.Empty -> addView(ui.panel().apply {
                    addView(ui.label(item.title, 25, heading = true))
                    if (item.showChoose) {
                        addView(ui.label("Pick a folder with your own movies or TV episodes.", 15, colors.smoke))
                        addView(ui.button("Choose folder", primary = true, action = choose), space())
                    }
                })
            }
        }
    }
}
