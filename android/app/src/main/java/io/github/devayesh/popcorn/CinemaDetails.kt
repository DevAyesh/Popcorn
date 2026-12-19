package io.github.devayesh.popcorn

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.doOnAttach
import java.util.Locale

/**
 * One Details destination, not a dialog. A series destination uses a local
 * episode list, so unmatched episodes stay playable without TMDB.
 */
internal class CinemaDetails(
    private val context: Context,
    private val ui: PopcornUi,
    private val film: Film,
    private val artwork: VideoArtwork,
    private val tmdb: TmdbClient,
    private val savedKey: () -> String?,
    private val resumeAt: (Film) -> Long,
    private val play: (Film) -> Unit,
    private val back: () -> Unit,
    private val episodes: List<Film> = emptyList(),
    private val seriesTitle: String? = null,
    private val openEpisode: (Film) -> Unit = {},
    private val durationOf: (Film) -> Long = { 0L },
    private val isWatched: (Film) -> Boolean = { false },
) {
    private val p = ui.palette
    private val dp = ui.dp
    private val episodeInfo = LibraryRules.episodeInfo(film.name)
    private val isSeries = seriesTitle != null
    private val preview = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val hero = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val poster = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = ui.surface(p.seat, 8)
        clipToOutline = true
        visibility = View.GONE
    }
    private val title = ui.label(seriesTitle ?: episodeInfo?.episodeTitle ?: film.title, 32, heading = true).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val metadata = ui.column()
    private val position = resumeAt(film).coerceAtLeast(0L)
    private val filmDetails = ui.column().apply {
        setPadding(0, dp(16), 0, 0)
    }
    private val header = ui.row().apply {
        minimumHeight = dp(56)
        setPadding(dp(8), 0, dp(16), 0)
        setBackgroundColor(p.curtain)
        addView(ui.iconButton(R.drawable.cinema_back, "Back") { back() },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(ui.label(if (isSeries) "Series" else "Details", 20, heading = true),
            LinearLayout.LayoutParams(0, -2, 1f))
    }
    val view = FrameLayout(context).apply {
        setBackgroundColor(p.velvet)
    }

    init {
        val outer = ui.column()
        outer.addView(header, LinearLayout.LayoutParams(-1, -2))
        val screen = context.resources.configuration
        val contentWidth = minOf(screen.screenWidthDp, 840)
        val body = ui.column().apply {
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        val scroll = CinemaWidthScroll(context, dp(840)).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(body, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(outer, FrameLayout.LayoutParams(-1, -1))
        val imageHeight = minOf((contentWidth - 32) * 9 / 16, (screen.screenHeightDp * .52).toInt(), 360)
            .coerceAtLeast(128)
        body.addView(FrameLayout(context).apply {
            background = ui.surface(p.seat, 12)
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(ui.icon(if (film.episode || isSeries) R.drawable.nav_shows else R.drawable.nav_movies, p.smoke),
                FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(hero, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, dp(imageHeight)))
        artwork.bind(preview, film.uri)
        body.addView(ui.row().apply {
            gravity = Gravity.TOP
            addView(poster, LinearLayout.LayoutParams(dp(84), dp(126)).apply { marginEnd = dp(12) })
            addView(ui.column().apply {
                addView(ui.label(category(), 13, p.smoke, heading = true))
                addView(title)
                addView(metadata)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, gap(16))
        if (!isSeries && isWatched(film)) body.addView(ui.label("Watched", 14, p.success), gap(8))
        if (position > 0) {
            body.addView(ui.label("Resume at ${time(position)}", 14, p.smoke), gap(8))
            val duration = durationOf(film)
            if (duration > 0) body.addView(progress(position, duration), gap(4, height = dp(3)))
        }
        body.addView(ui.button(if (position > 0) "Resume" else "Play", primary = true) { play(film) }.apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.cinema_play, 0, 0, 0)
            compoundDrawablesRelative[0]?.mutate()?.setTint(currentTextColor)
            compoundDrawablePadding = dp(8)
        }, gap(16))
        body.addView(filmDetails)
        if (episodes.isNotEmpty()) body.addView(episodeList(), gap(20))
        if (!isSeries) {
            val info = heading("Local file")
            body.addView(info, gap(24))
            body.addView(ui.label(film.name, 14, p.smoke).apply {
                setTextIsSelectable(true)
            }, gap(4))
        }
        if (!isSeries) view.doOnAttach { load() }
    }

    private fun category(): String = when {
        isSeries -> "SERIES  ·  ${episodes.size} ${if (episodes.size == 1) "episode" else "episodes"}"
        episodeInfo != null -> "SEASON ${episodeInfo.season}  ·  EPISODE ${episodeInfo.number}"
        film.episode -> "EPISODE"
        else -> "MOVIE"
    }

    private fun gap(top: Int, height: Int = -2) = LinearLayout.LayoutParams(-1, height).apply {
        topMargin = dp(top)
    }

    private fun heading(value: String, size: Int = 20) = ui.label(value, size, heading = true).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }

    private fun progress(position: Long, duration: Long): ProgressBar = ProgressBar(
        context, null, android.R.attr.progressBarStyleHorizontal
    ).apply {
        max = 1000
        progress = ((position.toDouble() / duration).coerceIn(0.0, 1.0) * max).toInt()
        progressTintList = ColorStateList.valueOf(p.butter)
        progressBackgroundTintList = ColorStateList.valueOf(p.seat)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun load() {
        val key = savedKey() ?: return
        filmDetails.removeAllViews()
        filmDetails.addView(ui.label("Loading TMDB details…", 14, p.smoke))
        tmdb.find(film, key) { result ->
            if (!view.isAttachedToWindow || savedKey() != key) return@find
            filmDetails.removeAllViews()
            metadata.removeAllViews()
            val data = result.value
            if (data == null) {
                filmDetails.addView(ui.label(result.note ?: "TMDB details are unavailable.", 14, p.smoke))
                if (result.note?.startsWith("Still loading") == true) {
                    filmDetails.addView(ui.button("Retry", action = ::load), gap(8))
                }
                return@find
            }
            data.backdrop?.let(hero::setImageBitmap)
            data.poster?.let {
                poster.setImageBitmap(it)
                poster.visibility = View.VISIBLE
            }
            if (data.title.isNotBlank()) title.text = data.title
            val points = listOfNotNull(
                data.year.takeIf { it.isNotBlank() },
                data.rating?.let(TmdbQuery::scoreLabel),
                data.runtimeMinutes?.takeIf { it > 0 }?.let { "$it min" }
            )
            if (points.isNotEmpty()) metadata.addView(ui.label(points.joinToString("  ·  "), 14, p.smoke))
            val genres = data.genres.filter(String::isNotBlank)
            if (genres.isNotEmpty()) metadata.addView(ui.label(genres.joinToString("  ·  "), 14, p.smoke), gap(4))
            if (data.description.isNotBlank()) {
                filmDetails.addView(heading("Overview"))
                filmDetails.addView(ui.label(data.description, 16), gap(4))
            }
            data.imdbId?.let { id ->
                filmDetails.addView(ui.button("View on IMDb") {
                    openCinemaLink(context, "https://www.imdb.com/title/$id/")
                }, gap(12))
            }
            if (data.cast.isNotEmpty()) {
                filmDetails.addView(heading("Cast"), gap(20))
                for (credit in data.cast.take(8)) {
                    val character = credit.character?.takeIf { it.isNotBlank() }
                    filmDetails.addView(ui.label(if (character == null) credit.name else "${credit.name} as $character",
                        15, p.smoke), gap(4))
                }
            }
            filmDetails.addView(ui.label("Metadata provided by TMDB", 12, p.smoke), gap(12))
            result.note?.takeIf { it.isNotBlank() }?.let {
                filmDetails.addView(ui.label(it, 13, p.smoke), gap(4))
            }
        }
    }

    private fun episodeList() = ui.column().apply {
        addView(heading("Episodes"))
        val seasons = episodes.groupBy { LibraryRules.episodeInfo(it.name)?.season }
            .entries.sortedBy { it.key ?: Int.MAX_VALUE }
        for ((season, items) in seasons) {
            addView(heading(if (season == null) "Other episodes" else "Season $season", 16), gap(12))
            val ordered = items.sortedWith(compareBy<Film> { LibraryRules.episodeInfo(it.name)?.number ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase(Locale.ROOT) })
            for (item in ordered) addView(episodeRow(item))
        }
    }

    private fun episodeRow(item: Film) = ui.row().apply {
        minimumHeight = dp(68)
        setPadding(0, dp(8), 0, dp(8))
        val info = LibraryRules.episodeInfo(item.name)
        val position = resumeAt(item).coerceAtLeast(0L)
        val duration = durationOf(item)
        val headline = info?.episodeTitle?.takeIf(String::isNotBlank) ?: item.title
        val extra = listOfNotNull(info?.let { "Episode ${it.number}" },
            duration.takeIf { it > 0 }?.let(::time),
            if (isWatched(item)) "Watched" else position.takeIf { it > 0 }?.let { "Resume at ${time(it)}" }
        )
        val body = ui.row().apply {
            minimumHeight = dp(52)
            isFocusable = true
            contentDescription = (listOf(headline) + extra).joinToString(", ")
            background = ui.ripple(8)
            setOnClickListener { openEpisode(item) }
            addView(FrameLayout(context).apply {
                background = ui.surface(p.seat, 8)
                clipToOutline = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(ui.icon(R.drawable.nav_shows, p.smoke),
                    FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    artwork.bind(this, item.uri)
                }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(80), dp(45)).apply { marginEnd = dp(8) })
            addView(ui.column().apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                setPadding(0, 0, dp(4), 0)
                addView(ui.label(headline, 15, heading = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (extra.isNotEmpty()) addView(ui.label(extra.joinToString("  ·  "), 12, p.smoke))
                if (duration > 0 && position > 0) addView(progress(position, duration), gap(3, dp(3)))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addView(body, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ui.iconButton(R.drawable.cinema_play, "${if (position > 0) "Resume" else "Play"} $headline") { play(item) },
            LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private fun time(millis: Long): String {
        val total = millis / 1000
        val seconds = total % 60
        val minutes = (total / 60) % 60
        val hours = total / 3600
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
            else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

/** Centers a readable column on a tablet without assuming full display width. */
internal class CinemaWidthScroll(context: Context, private val maximum: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = View.MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        if (available > 0) getChildAt(0)?.layoutParams?.width = minOf(available, maximum)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

internal fun openCinemaLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser is available.", Toast.LENGTH_SHORT).show()
    }
}
