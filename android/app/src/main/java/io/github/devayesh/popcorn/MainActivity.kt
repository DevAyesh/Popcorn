package io.github.devayesh.popcorn

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.content.res.Resources
import android.widget.FrameLayout
import android.content.res.Configuration
import android.provider.DocumentsContract
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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
    private lateinit var themeWipe: ThemeWipeController
    private var activeAppearance = "system"
    private lateinit var palette: Palette
    private var lightMode = false
    private val videoArtwork by lazy { VideoArtwork(this) }
    private val tmdb by lazy { TmdbClient(java.io.File(cacheDir, "tmdb-catalog")) }
    private var expanded = false
    private lateinit var cinemaPlayer: CinemaPlayer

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
            refresh(force = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val appearance = preferences.getString("theme", "system").orEmpty()
        val systemLight = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        val light = when (appearance) {
            "light" -> true
            "dark" -> false
            else -> systemLight
        }
        activeAppearance = appearance
        lightMode = light
        palette = cinemaViewPalette(dark = !light)
        val firstHome = savedInstanceState == null && cinemaSignatureMotionEnabled(this)
        configureCinemaLaunch(this, light, preference = appearance, fresh = savedInstanceState == null,
            signatureHandoff = firstHome)
        super.onCreate(savedInstanceState)
        val ui = PopcornUi(this, palette)
        val cinema = PopcornUi(this, PopcornTokens.dark)
        root = ui.column().apply { setBackgroundColor(palette.velvet) }
        val host = FrameLayout(this).apply { addView(root, FrameLayout.LayoutParams(-1, -1)) }
        themeWipe = ThemeWipeController(host) { ui.motionEnabled() }
        setBars(playing = false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        val page = LibraryPage.entries.find { it.name == savedInstanceState?.getString("page") } ?: LibraryPage.HOME
        library = LibraryScreen(
            this, page, savedInstanceState?.getString("query").orEmpty(),
            model = ViewModelProvider(this)[CinemaLibraryModel::class.java],
            dark = !light,
            appearance = appearance,
            launchBrand = firstHome && page == LibraryPage.HOME,
            choose = { picker.launch(null) },
            refresh = { refresh() },
            setAppearance = { next, origin ->
                if (next != activeAppearance) {
                    val nextLight = when (next) {
                        "light" -> true
                        "dark" -> false
                        else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
                    }
                    val changed = lightMode != nextLight
                    val apply = {
                        activeAppearance = next
                        preferences.edit().putString("theme", next).apply()
                        lightMode = nextLight
                        palette = cinemaViewPalette(dark = !nextLight)
                        setTheme(if (nextLight) R.style.PopcornLightTheme else R.style.PopcornDarkTheme)
                        if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(when (next) {
                            "light" -> R.style.CinemaLightSplash
                            "dark" -> R.style.CinemaDarkSplash
                            else -> Resources.ID_NULL
                        })
                        root.setBackgroundColor(palette.velvet)
                        library.updateAppearance(next, !nextLight)
                    }
                    if (changed) themeWipe.reveal(origin, apply = apply, onFinished = { setBars(playing = false) })
                    else {
                        apply()
                        setBars(playing = false)
                    }
                }
            },
            resumeAt = { preferences.getLong("resume:${it.uri}", 0L) },
            durationOf = { preferences.getLong("duration:${it.uri}", 0L) },
            isWatched = { preferences.getBoolean("watched:${it.uri}", false) },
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
        cinemaPlayer = CinemaPlayer(this, cinema, onBack = ::closeVideo, onFullscreen = ::fullscreen)
        root.addView(library.view, LinearLayout.LayoutParams(-1, -1))
        root.addView(cinemaPlayer.view, LinearLayout.LayoutParams(-1, -1))
        setContentView(host)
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
            if (savedInstanceState.getBoolean("fullscreen")) fullscreen(true)
        }
    }

    private fun setBars(playing: Boolean) {
        val light = !playing && lightMode
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (light) SystemBarStyle.light(transparent, 0x66000000) else SystemBarStyle.dark(transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        root.setBackgroundColor(if (playing) PopcornTokens.dark.velvet else palette.velvet)
        ViewCompat.requestApplyInsets(root)
    }

    private fun refresh(force: Boolean = false) {
        if (!force && library.isScanning) return
        scanTask?.cancel(true)
        val generation = ++scanGeneration
        val uri = preferences.getString("folder", null)?.let(Uri::parse)
        if (uri == null) {
            library.update(emptyList(), "")
            return
        }
        val folderName = runCatching { DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/').substringAfterLast(':') }.getOrNull()
        library.update(emptyList(), "Scanning your folder…", canChoose = false, folderName = folderName)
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
                    library.update(films, message, folderName = folderName)
                }.onFailure {
                    library.update(emptyList(), "Could not scan this folder. Choose it again to restore access.", folderName = folderName, preserve = true)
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
        cinemaPlayer.showTitle(LibraryRules.title(selected?.name.orEmpty()))
        library.view.visibility = View.GONE
        cinemaPlayer.view.visibility = View.VISIBLE
        setBars(playing = true)
    }

    private fun fullscreen(enabled: Boolean) {
        expanded = enabled
        cinemaPlayer.setFullscreen(enabled)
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
        cinemaPlayer.player = next
        next.setAudioAttributes(AudioAttributes.DEFAULT, true)
        next.setHandleAudioBecomingNoisy(true)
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
            val edit = preferences.edit().putLong("resume:${film.uri}", position)
            if (current.duration > 0) edit.putLong("duration:${film.uri}", current.duration)
            if (current.playbackState == Player.STATE_ENDED) edit.putBoolean("watched:${film.uri}", true)
            else if (position > 0) edit.putBoolean("watched:${film.uri}", false)
            edit.apply()
        }
        cinemaPlayer.player = null
        player = null
        current.release()
    }

    private fun closeVideo() {
        if (expanded) fullscreen(false)
        releaseVideo()
        selected = null
        cinemaPlayer.view.visibility = View.GONE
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
        if (::themeWipe.isInitialized) themeWipe.close()
        if (::library.isInitialized) library.cancelLaunch()
        releaseVideo()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", library.page.name)
        outState.putString("query", library.query)
        outState.putBoolean("fullscreen", expanded)
        selected?.let {
            outState.putString("playing", it.uri.toString())
            outState.putString("title", it.name)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (::themeWipe.isInitialized) themeWipe.close()
        scanTask?.cancel(true)
        scanner.shutdownNow()
        videoArtwork.close()
        tmdb.close()
        super.onDestroy()
    }
}
