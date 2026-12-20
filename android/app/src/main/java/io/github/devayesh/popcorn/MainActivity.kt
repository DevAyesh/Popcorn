package io.github.devayesh.popcorn

import android.content.Intent
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import android.media.AudioManager
import android.widget.Toast
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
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
    private var scanSignal: CancellationSignal? = null
    private var scanGeneration = 0
    private var selected: Film? = null
    private var player: ExoPlayer? = null
    private lateinit var library: LibraryScreen
    private lateinit var libraryModel: CinemaLibraryModel
    private var playerOrientation = 0
    private var libraryOrientationBeforePlayback = Configuration.ORIENTATION_UNDEFINED
    private var restoringLockedLibraryOrientation = false
    private var initialBrightness: Float? = null
    private var enteringPip = false
    private var resumeAfterSubtitle = false
    private var resumeAfterRotation = false
    private var cancelTitleLookup: (() -> Unit)? = null
    private val mediaPreferences by lazy { PlaybackPreferences(preferences) }
    private val watchHistory by lazy { WatchHistory(preferences) }
    private var playingWatchRevision = 0L
    private lateinit var root: LinearLayout
    private lateinit var themeWipe: ThemeWipeController
    private var activeAppearance = "system"
    private lateinit var palette: Palette
    private var lightMode = false
    private val videoArtwork by lazy { VideoArtwork(this) }
    private val tmdb by lazy {
        TmdbClient(java.io.File(cacheDir, "tmdb-catalog"), java.io.File(filesDir, "tmdb-manual-matches.json"))
    }
    private var onboardingStep: OnboardingStep? = null
    private var onboardingScanGeneration: Int? = null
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
            if (onboardingStep == OnboardingStep.Folder) onboardingScanGeneration = scanGeneration + 1
            refresh(force = true, replacingFolder = previous != uri)
        }
    }

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val film = selected
        if (uri == null || film == null) return@registerForActivityResult
        val displayName = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        val mime = subtitleMime(displayName, runCatching { contentResolver.getType(uri) }.getOrNull())
        if (mime == null) {
            Toast.makeText(this, "Choose an SRT, WebVTT, SSA, ASS, or TTML subtitle.", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        val persisted = runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        temporarySubtitle = film.uri.toString() to (uri to mime)
        if (persisted) mediaPreferences.saveSubtitle(film.uri.toString(), uri.toString(), mime)
        val position = player?.currentPosition ?: preferences.getLong("resume:${film.uri}", 0L)
        val media = player
        if (media != null) {
            val shouldPlay = resumeAfterSubtitle || media.playWhenReady
            media.setMediaItem(playableItem(film), position)
            media.prepare()
            media.playWhenReady = shouldPlay
        } else {
            preferences.edit().putLong("resume:${film.uri}", position).apply()
            startVideo(autoplay = resumeAfterSubtitle)
        }
        resumeAfterSubtitle = false
    }
    private var temporarySubtitle: Pair<String, Pair<Uri, String>>? = null

    private fun restoreOnboarding(): OnboardingStep? {
        val stored = preferences.getString("onboarding_step_v1", null)
        val existingPreferences = preferences.all.keys.any {
            it == "folder" || it == "theme" || it == "tmdb_key" ||
                it.startsWith("resume:") || it.startsWith("watched:")
        }
        @Suppress("DEPRECATION")
        val previousInstall = runCatching { packageManager.getPackageInfo(packageName, 0) }
            .getOrNull()?.let { it.firstInstallTime < it.lastUpdateTime } ?: false
        return when (resolveOnboardingEntry(stored, existingPreferences, previousInstall)) {
            OnboardingEntry.Completed -> {
                if (stored != "done") preferences.edit().putString("onboarding_step_v1", "done").apply()
                null
            }
            OnboardingEntry.Welcome -> OnboardingStep.Welcome
            OnboardingEntry.Folder -> OnboardingStep.Folder
            OnboardingEntry.Tmdb -> OnboardingStep.Tmdb
        }
    }

    private fun showOnboarding(step: OnboardingStep?) {
        onboardingStep = step
        onboardingScanGeneration = null
        val stored = when (step) {
            OnboardingStep.Welcome -> "welcome"
            OnboardingStep.Folder -> "folder"
            OnboardingStep.Tmdb -> "tmdb"
            null -> "done"
        }
        preferences.edit().putString("onboarding_step_v1", stored).apply()
        library.setOnboarding(step)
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
        onboardingStep = restoreOnboarding()
        if (onboardingStep == OnboardingStep.Folder && preferences.contains("folder")) {
            onboardingScanGeneration = scanGeneration + 1
        }
        val ui = PopcornUi(this, palette)
        val cinema = PopcornUi(this, PopcornTokens.dark)
        root = ui.column().apply { setBackgroundColor(palette.velvet) }
        val host = FrameLayout(this).apply { addView(root, FrameLayout.LayoutParams(-1, -1)) }
        themeWipe = ThemeWipeController(host) { ui.motionEnabled() }
        setBars(playing = false)
        volumeControlStream = AudioManager.STREAM_MUSIC
        libraryModel = ViewModelProvider(this)[CinemaLibraryModel::class.java]
        val page = LibraryPage.entries.find { it.name == savedInstanceState?.getString("page") } ?: LibraryPage.HOME
        library = LibraryScreen(
            this, page, savedInstanceState?.getString("query").orEmpty(),
            model = libraryModel,
            dark = !light,
            appearance = appearance,
            launchBrand = firstHome && page == LibraryPage.HOME,
            choose = { picker.launch(null) },
            initialOnboardingStep = onboardingStep,
            onOnboardingStep = ::showOnboarding,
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
            isWatched = watchHistory::isWatched,
            setWatched = { films, value ->
                watchHistory.setWatched(films, value)
                library.updateResume()
            },
            setSeriesWatched = { films, value ->
                watchHistory.setSeriesWatched(films.asSequence().map { it.uri.toString() }, value)
                    ?.also { library.updateResume() }
            },
            undoSeriesWatched = { token ->
                watchHistory.undoSeriesWatched(token)
                library.updateResume()
            },
            episodeGrid = { watchHistory.gridEpisodes },
            setEpisodeGrid = { watchHistory.gridEpisodes = it },
            artwork = videoArtwork,
            tmdb = tmdb,
            savedKey = { preferences.getString("tmdb_key", null) },
            saveKey = { key ->
                preferences.edit().putString("tmdb_key", key).apply()
                tmdb.invalidate()
            },
            play = { film -> openVideo(film) },
            playbackPreferences = mediaPreferences,
        )
        cinemaPlayer = CinemaPlayer(this, cinema, onBack = ::closeVideo, onFullscreen = ::fullscreen,
            windowBrightness = ::currentBrightness, setWindowBrightness = ::adjustBrightness,
            orientation = { playerOrientation }, setOrientation = { applyOrientation(it) }, rotate = ::rotatePlayer,
            pickSubtitle = {
                resumeAfterSubtitle = player?.playWhenReady == true
                // MIME types vary across document providers; validate before attaching.
                subtitlePicker.launch(arrayOf("*/*"))
            },
            enterPip = (::putInPip).takeIf { supportsPip() },
            autoNext = { mediaPreferences.autoNext }, setAutoNext = { mediaPreferences.autoNext = it },
            defaultFit = { mediaPreferences.defaultFit }, setDefaultFit = { mediaPreferences.defaultFit = it },
            captionPreferences = mediaPreferences)
        ViewCompat.setOnApplyWindowInsetsListener(library.view) { view, insets ->
            val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        root.addView(library.view, LinearLayout.LayoutParams(-1, -1))
        root.addView(cinemaPlayer.view, LinearLayout.LayoutParams(-1, -1))
        setContentView(host)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (cinemaPlayer.unlockIfLocked()) return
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
            val savedUri = Uri.parse(uri)
            selected = libraryModel.ui.value.films.firstOrNull { it.uri == savedUri }
                ?: Film(savedUri, savedInstanceState.getString("title").orEmpty(), location = restoreMediaLocation(savedInstanceState))
            playingWatchRevision = selected?.let(watchHistory::revision) ?: 0L
            initialBrightness = window.attributes.screenBrightness
            libraryOrientationBeforePlayback = savedInstanceState.getInt(
                "libraryOrientationBeforePlayback", Configuration.ORIENTATION_UNDEFINED,
            )
            playerOrientation = savedInstanceState.getInt("playerOrientation", mediaPreferences.orientation)
            resumeAfterRotation = savedInstanceState.getBoolean("playerAutoplay", false)
            showVideo()
            applyOrientation(playerOrientation, persist = false)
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

    private fun refresh(force: Boolean = false, replacingFolder: Boolean = false) {
        if (!force && library.isScanning) return
        scanSignal?.cancel()
        scanSignal = null
        scanTask?.cancel(true)
        val generation = ++scanGeneration
        val uri = preferences.getString("folder", null)?.let(Uri::parse)
        if (uri == null) {
            library.update(emptyList(), "")
            return
        }
        val previousFilms = if (replacingFolder) emptyList() else libraryModel.ui.value.films
        library.update(emptyList(), "Scanning your folder…", canChoose = false, preserve = !replacingFolder)
        val signal = CancellationSignal().also { scanSignal = it }
        scanTask = scanner.submit {
            var folderName: String? = null
            val result = runCatching {
                val rootId = DocumentsContract.getTreeDocumentId(uri)
                val name = selectedFolderName(uri, rootId, signal) ?: "Selected folder"
                folderName = name
                scan(uri, MediaFolder(rootId, name), signal, previousFilms)
            }
            runOnUiThread {
                if (isDestroyed || signal.isCanceled || generation != scanGeneration) return@runOnUiThread
                scanSignal = null
                scanTask = null
                result.onSuccess { (films, report) ->
                    val message = when {
                        report.truncated -> "${films.size} videos found in the first 10,000 entries. Choose a smaller folder for the rest."
                        report.inaccessibleFolders > 0 ->
                            "${films.size} videos found. Some folders could not be opened."
                        films.isEmpty() -> "No video files found. Choose another folder or refresh."
                        films.size == 1 -> "1 video · Stored on your device"
                        else -> "${films.size} videos · Stored on your device"
                    }
                    library.update(films, message, folderName = folderName)
                    if (onboardingScanGeneration == generation) {
                        onboardingScanGeneration = null
                        if (films.isNotEmpty() && onboardingStep == OnboardingStep.Folder) {
                            showOnboarding(OnboardingStep.Tmdb)
                        }
                    }
                    selected?.let { current ->
                        films.firstOrNull { it.uri == current.uri }?.let { canonical ->
                            if (current.identity != canonical.identity) {
                                selected = canonical
                                showVideo()
                            } else updateEpisodeNavigation()
                        }
                    }
                }.onFailure {
                    if (onboardingScanGeneration == generation) onboardingScanGeneration = null
                    library.update(emptyList(), "Could not scan this folder. Choose it again to restore access.", folderName = folderName, preserve = !replacingFolder)
                }
            }
        }
    }

    private fun selectedFolderName(tree: Uri, rootId: String, signal: CancellationSignal): String? = try {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        contentResolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null, signal)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf(String::isNotBlank) else null
        }
    } catch (_: SecurityException) {
        null // A provider may still allow enumeration of the selected tree.
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun scan(
        tree: Uri, rootFolder: MediaFolder, signal: CancellationSignal, previousFilms: List<Film>,
    ): Pair<List<Film>, LibraryScan.Result> {
        val fields = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val sizedFields = fields + DocumentsContract.Document.COLUMN_SIZE
        var providerSupportsSize = true
        val report = LibraryScan.walk(tree.toString(), rootFolder) { id, consume ->
            try {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
                signal.throwIfCanceled()
                val cursor = if (providerSupportsSize) {
                    try {
                        contentResolver.query(children, sizedFields, null, null, null, signal)
                    } catch (_: IllegalArgumentException) {
                        providerSupportsSize = false
                        contentResolver.query(children, fields, null, null, null, signal)
                    }
                } else contentResolver.query(children, fields, null, null, null, signal)
                if (cursor == null) false else cursor.use {
                    val sizeColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    while (it.moveToNext()) {
                        signal.throwIfCanceled()
                        val childId = it.getString(0) ?: continue
                        val name = it.getString(1) ?: continue
                        val mime = it.getString(2)
                        val size = if (sizeColumn >= 0 && !it.isNull(sizeColumn)) it.getLong(sizeColumn).takeIf { bytes -> bytes >= 0 } else null
                        val item = LibraryScan.Document(childId, name, mime, it.getLong(3),
                            mime == DocumentsContract.Document.MIME_TYPE_DIR, sizeBytes = size)
                        if (!consume(item)) break
                    }
                    true
                }
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
        }
        val previousByUri = previousFilms.associateBy { it.uri }
        val films = report.media.map { (document, location) ->
            signal.throwIfCanceled()
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, document.id)
            val previous = previousByUri[uri]
            if (previous != null && previous.name == document.name && previous.modified == document.modified &&
                previous.sizeBytes == document.sizeBytes && previous.location == location) previous
            else Film(uri, document.name, document.modified, location, sizeBytes = document.sizeBytes)
        }.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
        return films to report
    }

    private fun openVideo(film: Film, autoplay: Boolean = true) {
        val continuing = selected != null
        if (continuing && selected?.uri == film.uri) return
        val existing = player
        cinemaPlayer.stopInteraction()
        if (!continuing) {
            restoringLockedLibraryOrientation = false
            libraryOrientationBeforePlayback = if (isRotationLocked()) resources.configuration.orientation
                else Configuration.ORIENTATION_UNDEFINED
            initialBrightness = window.attributes.screenBrightness
            cinemaPlayer.resetSession()
        }
        if (existing != null) savePlayback(existing)
        selected = film
        playingWatchRevision = watchHistory.revision(film)
        showVideo()
        if (existing != null) {
            existing.setMediaItem(playableItem(film), preferences.getLong("resume:${film.uri}", 0L))
            existing.prepare()
            existing.playWhenReady = autoplay
        } else startVideo(autoplay)
        if (!continuing) applyOrientation(mediaPreferences.orientation, persist = false)
        library.updateResume()
    }

    private fun showVideo() {
        val film = selected ?: return
        val identity = film.identity
        val season = identity.season
        val episode = identity.episodeNumber
        val byline = if (season != null && episode != null) {
            val code = String.format(java.util.Locale.ROOT, "S%02dE%02d", season, episode)
            identity.episodeTitle?.takeIf { it.isNotBlank() }?.let { "$code · $it" } ?: code
        } else null
        cinemaPlayer.showTitle(identity.seriesTitle ?: identity.displayTitle, byline)
        cancelTitleLookup?.invoke()
        cancelTitleLookup = null
        val key = preferences.getString("tmdb_key", null)?.takeIf(String::isNotBlank)
        if (byline != null && key != null && identity.seriesTitle != null) {
            val episodeCode = byline.substringBefore(" · ")
            cancelTitleLookup = tmdb.findEpisodePreview(film, key) { response ->
                val label = response.value?.title?.takeIf(String::isNotBlank)
                if (label != null && !isDestroyed && selected?.uri == film.uri && selected?.identity == identity) {
                    cinemaPlayer.setEpisodeByline("$episodeCode · $label")
                }
            }
        }
        updateEpisodeNavigation()
        library.view.visibility = View.GONE
        cinemaPlayer.view.visibility = View.VISIBLE
        setBars(playing = true)
        syncImmersion()
    }

    private fun updateEpisodeNavigation() {
        val film = selected ?: return
        val episodes = orderedLocalEpisodes(libraryModel.ui.value.films, film)
        val selectedIndex = episodes.indexOfFirst { it.uri == film.uri }
        cinemaPlayer.updateEpisodes(episodes.map { item ->
            val id = item.identity
            val code = String.format(java.util.Locale.ROOT, "S%02dE%02d", id.season ?: 0, id.episodeNumber ?: 0)
            val label = id.episodeTitle?.takeIf { it.isNotBlank() }?.let { "$code · $it" } ?: "$code · ${item.name}"
            CinemaPlayer.EpisodeChoice(label, id.season to id.episodeNumber) { openVideo(item) }
        }, selectedIndex)
    }

    private fun fullscreen(enabled: Boolean) {
        expanded = enabled
        cinemaPlayer.setFullscreen(enabled)
        syncImmersion()
    }

    private fun syncImmersion() {
        val controller = WindowInsetsControllerCompat(window, root)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (expanded && selected != null) controller.hide(WindowInsetsCompat.Type.systemBars())
        else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyOrientation(choice: Int, persist: Boolean = true) {
        playerOrientation = choice.coerceIn(0, 2)
        if (persist) mediaPreferences.orientation = playerOrientation
        requestedOrientation = when (playerOrientation) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun isRotationLocked(): Boolean =
        Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0

    private fun restoreLibraryOrientation() {
        // A manual player rotation can become the display's last rotation.
        // When rotation was locked before playback, return to the library's
        // prior orientation without writing to the system's rotation settings.
        val before = libraryOrientationBeforePlayback
        libraryOrientationBeforePlayback = Configuration.ORIENTATION_UNDEFINED
        val restore = if (before != resources.configuration.orientation && isRotationLocked()) {
            when (before) {
                Configuration.ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                Configuration.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        } else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        restoringLockedLibraryOrientation = restore != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        requestedOrientation = restore
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && restoringLockedLibraryOrientation && !isRotationLocked()) {
            restoringLockedLibraryOrientation = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun rotatePlayer() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyOrientation(if (landscape) 1 else 2, persist = false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val playback = selected != null
        setBars(playing = playback)
        if (playback) syncImmersion()
    }

    private fun currentBrightness(): Float =
        window.attributes.screenBrightness.takeIf { it >= 0f }
            ?: (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)

    private fun adjustBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    private fun supportsPip(): Boolean = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun putInPip() {
        if (Build.VERSION.SDK_INT < 26 || !supportsPip() || selected == null) return
        val size = cinemaPlayer.displaySize()
        val ratio = if (size.width > 0 && size.height > 0)
            (size.width * size.pixelWidthHeightRatio / size.height).coerceIn(.45f, 2.3f) else 16f / 9f
        enteringPip = runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((ratio * 1000).toInt(), 1000)).build())
        }.getOrDefault(false)
    }

    private fun inPip(): Boolean = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        enteringPip = false
        cinemaPlayer.setPictureInPicture(inPictureInPictureMode)
        if (!inPictureInPictureMode && selected != null) syncImmersion()
    }

    private fun playableItem(film: Film): MediaItem {
        val builder = MediaItem.Builder().setUri(film.uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(film.identity.displayTitle).build())
        val path = film.uri.toString()
        val caption = temporarySubtitle?.takeIf { it.first == path }?.second
            ?: mediaPreferences.subtitle(path)?.let { Uri.parse(it.first) to it.second }
        if (caption != null) {
            val readable = runCatching {
                contentResolver.openAssetFileDescriptor(caption.first, "r")?.use { true } == true
            }.getOrDefault(false)
            if (readable) builder.setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(caption.first).setMimeType(caption.second)
                    .setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT).build()
            ))
        }
        return builder.build()
    }

    private fun startVideo(autoplay: Boolean) {
        val film = selected ?: return
        if (player != null) return
        val next = ExoPlayer.Builder(this).setSeekBackIncrementMs(PlayerGestureRules.SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(PlayerGestureRules.SEEK_INCREMENT_MS).build()
        player = next
        cinemaPlayer.player = next
        next.setAudioAttributes(AudioAttributes.DEFAULT, true)
        next.setHandleAudioBecomingNoisy(true)
        next.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val ended = selected
                if (playbackState != Player.STATE_ENDED || ended == null || !mediaPreferences.autoNext) return
                // Player callbacks are delivered during state changes; move to the next item after the callback.
                window.decorView.post {
                    if (player !== next || selected?.uri != ended.uri || next.playbackState != Player.STATE_ENDED) return@post
                    val queue = orderedLocalEpisodes(libraryModel.ui.value.films, ended)
                    val index = queue.indexOfFirst { it.uri == ended.uri }
                    if (index >= 0) {
                        val identity = ended.identity
                        queue.asSequence().drop(index + 1).firstOrNull {
                            it.identity.season != identity.season || it.identity.episodeNumber != identity.episodeNumber
                        }?.let { openVideo(it) }
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        })
        next.setMediaItem(playableItem(film), preferences.getLong("resume:${film.uri}", 0L))
        next.prepare()
        next.playWhenReady = autoplay
    }

    private fun savePlayback(current: Player) {
        val film = selected ?: return
        if (current.playerError != null || current.playbackState == Player.STATE_IDLE) return
        watchHistory.savePlayback(film, current.currentPosition, current.duration,
            current.playbackState == Player.STATE_ENDED, playingWatchRevision)
    }

    private fun releaseVideo() {
        val current = player ?: return
        savePlayback(current)
        cinemaPlayer.player = null
        player = null
        current.release()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun closeVideo() {
        cancelTitleLookup?.invoke()
        cancelTitleLookup = null
        if (expanded) fullscreen(false)
        releaseVideo()
        selected = null
        temporarySubtitle = null
        initialBrightness?.let(::adjustBrightness)
        initialBrightness = null
        cinemaPlayer.resetSession()
        restoreLibraryOrientation()
        cinemaPlayer.view.visibility = View.GONE
        library.view.visibility = View.VISIBLE
        setBars(playing = false)
        syncImmersion()
        library.updateResume()
    }

    override fun onStart() {
        super.onStart()
        if (restoringLockedLibraryOrientation) {
            restoringLockedLibraryOrientation = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        startVideo(autoplay = resumeAfterRotation)
        resumeAfterRotation = false
    }

    override fun onPause() {
        cinemaPlayer.stopInteraction()
        if (!inPip() && !enteringPip) {
            resumeAfterRotation = isChangingConfigurations && player?.playWhenReady == true
            player?.pause()
        }
        super.onPause()
    }

    override fun onStop() {
        if (::themeWipe.isInitialized) themeWipe.close()
        if (::library.isInitialized) library.cancelLaunch()
        if (!inPip()) releaseVideo()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", library.page.name)
        outState.putString("query", library.query)
        outState.putBoolean("fullscreen", expanded)
        outState.putInt("playerOrientation", playerOrientation)
        outState.putInt("libraryOrientationBeforePlayback", libraryOrientationBeforePlayback)
        outState.putBoolean("playerAutoplay", resumeAfterRotation)
        selected?.let {
            it.saveLocation(outState)
            outState.putString("playing", it.uri.toString())
            outState.putString("title", it.name)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::library.isInitialized) videoArtwork.trimMemory(level)
    }

    override fun onDestroy() {
        if (::themeWipe.isInitialized) themeWipe.close()
        if (::cinemaPlayer.isInitialized) releaseVideo()
        cancelTitleLookup?.invoke()
        scanSignal?.cancel()
        scanTask?.cancel(true)
        scanner.shutdownNow()
        videoArtwork.close()
        tmdb.close()
        super.onDestroy()
    }
}
