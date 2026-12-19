package io.github.devayesh.popcorn

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors
import java.util.concurrent.Future

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val preferences by lazy { getSharedPreferences("popcorn", MODE_PRIVATE) }
    private val scanner = Executors.newSingleThreadExecutor()
    private var scanTask: Future<*>? = null
    private var scanGeneration = 0
    private var selected: Film? = null
    private var player: ExoPlayer? = null
    private lateinit var library: LibraryScreen
    private lateinit var root: LinearLayout
    private lateinit var palette: Palette
    private val videoArtwork by lazy { VideoArtwork(this) }
    private val tmdb by lazy { TmdbClient(java.io.File(cacheDir, "tmdb-catalog")) }
    private lateinit var playbackHeader: LinearLayout
    private lateinit var playbackActions: LinearLayout
    private var expanded = false
    private lateinit var playback: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var playbackTitle: TextView
    private lateinit var playbackError: TextView

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isFailure) {
                library.update(emptyList(), "Could not read that folder. Choose another folder.")
                return@registerForActivityResult
            }
            val previous = preferences.getString("folder", null)?.let(Uri::parse)
            preferences.edit().putString("folder", uri.toString()).apply()
            if (previous != null && previous != uri) runCatching {
                contentResolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val light = preferences.getString("theme", "dark") == "light"
        palette = if (light) PopcornTokens.light else PopcornTokens.dark
        if (light) setTheme(R.style.PopcornLightTheme)
        super.onCreate(savedInstanceState)
        val ui = PopcornUi(this, palette)
        val cinema = PopcornUi(this, PopcornTokens.dark)
        val animateLaunch = savedInstanceState == null && ui.motionEnabled()
        root = ui.column().apply { setBackgroundColor(palette.velvet) }
        setBars(playing = false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        val page = LibraryPage.entries.find { it.name == savedInstanceState?.getString("page") } ?: LibraryPage.HOME
        library = LibraryScreen(
            this, ui, page, savedInstanceState?.getString("query").orEmpty(),
            choose = { picker.launch(null) },
            refresh = ::refresh,
            switchTheme = {
                preferences.edit().putString("theme", if (light) "dark" else "light").apply()
                recreate()
            },
            resumeAt = { preferences.getLong("resume:${it.uri}", 0L) },
            artwork = videoArtwork,
            tmdb = tmdb,
            savedKey = { preferences.getString("tmdb_key", null) },
            saveKey = { key ->
                preferences.edit().putString("tmdb_key", key).apply()
                tmdb.invalidate()
            },
            play = { film ->
                selected = film
                showVideo()
                startVideo(autoplay = true)
            }
        )
        playback = cinema.column().apply {
            setBackgroundColor(PopcornTokens.dark.velvet)
            visibility = View.GONE
            playbackHeader = cinema.row().apply {
                setPadding(cinema.dp(12), cinema.dp(4), cinema.dp(12), cinema.dp(4))
                addView(cinema.button("‹  Library") { closeVideo() })
                playbackTitle = cinema.label("", 22, heading = true).apply {
                    setPadding(cinema.dp(12), 0, 0, 0)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                addView(playbackTitle, LinearLayout.LayoutParams(0, -2, 1f))
            }
            addView(playbackHeader)
            playbackError = cinema.label("", 16, PopcornTokens.dark.danger).apply { visibility = View.GONE }
            addView(playbackError)
            playerView = PlayerView(this@MainActivity).apply {
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                controllerShowTimeoutMs = 3_000
                setFullscreenButtonClickListener { full -> fullscreen(full) }
            }
            addView(playerView, LinearLayout.LayoutParams(-1, 0, 1f))
            playbackActions = cinema.row().apply {
                setPadding(cinema.dp(12), 0, cinema.dp(12), cinema.dp(4))
                addView(cinema.button("−10 s") { player?.seekBack() })
                addView(cinema.button("+10 s") { player?.seekForward() })
                addView(cinema.button("Playback") {
                    player?.let { PlaybackMenu(this@MainActivity, it, playerView) { fullscreen(!expanded) }.show() }
                })
            }
            addView(playbackActions)
        }
        root.addView(library.view, LinearLayout.LayoutParams(-1, -1))
        root.addView(playback, LinearLayout.LayoutParams(-1, -1))
        if (animateLaunch) {
            val host = FrameLayout(this)
            host.addView(root, FrameLayout.LayoutParams(-1, -1))
            addLaunchReveal(host, cinema)
            setContentView(host)
        } else setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (expanded) fullscreen(false)
                else if (selected != null) closeVideo()
                else if (!library.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        refresh()
        val uri = savedInstanceState?.getString("playing")
        if (uri != null) {
            selected = Film(Uri.parse(uri), savedInstanceState.getString("title").orEmpty())
            showVideo()
        }
    }

    private fun setBars(playing: Boolean) {
        val light = !playing && palette == PopcornTokens.light
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (light) SystemBarStyle.light(transparent, 0x66000000) else SystemBarStyle.dark(transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        root.setBackgroundColor(if (playing) PopcornTokens.dark.velvet else palette.velvet)
        ViewCompat.requestApplyInsets(root)
    }

    private fun refresh() {
        scanTask?.cancel(true)
        val generation = ++scanGeneration
        val uri = preferences.getString("folder", null)?.let(Uri::parse)
        if (uri == null) {
            library.update(emptyList(), "")
            return
        }
        library.update(emptyList(), "Scanning your folder…", canChoose = false)
        scanTask = scanner.submit {
            val result = runCatching { scan(uri) }
            runOnUiThread {
                if (isDestroyed || generation != scanGeneration) return@runOnUiThread
                result.onSuccess { (films, truncated) ->
                    val message = when {
                        truncated -> "${films.size} videos found in the first 10,000 entries. Choose a smaller folder for the rest."
                        films.isEmpty() -> "No video files found. Choose another folder or refresh."
                        films.size == 1 -> "1 video · Stored on your device"
                        else -> "${films.size} videos · Stored on your device"
                    }
                    library.update(films, message)
                }.onFailure {
                    library.update(emptyList(), "Could not scan this folder. Choose it again to restore access.")
                }
            }
        }
    }

    private fun scan(tree: Uri): Pair<List<Film>, Boolean> {
        val pending = ArrayDeque<String>().apply { add(DocumentsContract.getTreeDocumentId(tree)) }
        val seen = mutableSetOf<String>()
        val films = mutableListOf<Film>()
        val fields = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        var entries = 0
        while (pending.isNotEmpty() && !Thread.currentThread().isInterrupted) {
            val parent = pending.removeFirst()
            if (!seen.add(parent)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val cursor = contentResolver.query(children, fields, null, null, null)
                ?: error("Folder is unavailable")
            cursor.use {
                while (!Thread.currentThread().isInterrupted && it.moveToNext()) {
                    if (++entries > 10_000) return films.sortedBy { film -> film.name.lowercase() } to true
                    val id = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    val mime = it.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) pending.addLast(id)
                    else if (LibraryRules.isVideo(name, mime)) {
                        films += Film(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, it.getLong(3))
                    }
                }
            }
        }
        return films.sortedBy { it.name.lowercase() } to false
    }

    private fun showVideo() {
        playbackTitle.text = LibraryRules.title(selected?.name.orEmpty())
        playbackError.visibility = View.GONE
        library.view.visibility = View.GONE
        playback.visibility = View.VISIBLE
        setBars(playing = true)
    }

    private fun fullscreen(enabled: Boolean) {
        expanded = enabled
        playbackHeader.visibility = if (enabled) View.GONE else View.VISIBLE
        playbackActions.visibility = if (enabled) View.GONE else View.VISIBLE
        playerView.setFullscreenButtonState(enabled)
        val controller = WindowInsetsControllerCompat(window, root)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) controller.hide(WindowInsetsCompat.Type.systemBars())
        else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun startVideo(autoplay: Boolean) {
        val film = selected ?: return
        if (player != null) return
        val next = ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000).build()
        player = next
        playerView.player = next
        next.setAudioAttributes(AudioAttributes.DEFAULT, true)
        next.setHandleAudioBecomingNoisy(true)
        next.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError.text = "Could not play this file. The format, codec, or folder access may be unsupported."
                playbackError.visibility = View.VISIBLE
            }
        })
        val media = MediaItem.Builder().setUri(film.uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(film.name).build()).build()
        next.setMediaItem(media, preferences.getLong("resume:${film.uri}", 0L))
        next.prepare()
        next.playWhenReady = autoplay
    }

    private fun releaseVideo() {
        val current = player ?: return
        val film = selected
        if (film != null && current.playerError == null && current.playbackState != Player.STATE_IDLE) {
            val position = if (current.playbackState == Player.STATE_ENDED) 0L else current.currentPosition
            preferences.edit().putLong("resume:${film.uri}", position).apply()
        }
        playerView.player = null
        player = null
        current.release()
    }

    private fun closeVideo() {
        if (expanded) fullscreen(false)
        releaseVideo()
        selected = null
        playback.visibility = View.GONE
        library.view.visibility = View.VISIBLE
        setBars(playing = false)
        library.updateResume()
    }

    override fun onStart() {
        super.onStart()
        startVideo(autoplay = false)
    }

    override fun onPause() {
        player?.pause()
        super.onPause()
    }

    override fun onStop() {
        releaseVideo()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", library.page.name)
        outState.putString("query", library.query)
        selected?.let {
            outState.putString("playing", it.uri.toString())
            outState.putString("title", it.name)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        scanTask?.cancel(true)
        scanner.shutdownNow()
        videoArtwork.close()
        tmdb.close()
        super.onDestroy()
    }
}
