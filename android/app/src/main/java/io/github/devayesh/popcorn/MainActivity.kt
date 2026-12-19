package io.github.devayesh.popcorn

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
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
    private data class Film(val uri: Uri, val name: String)
    private val preferences by lazy { getSharedPreferences("popcorn", MODE_PRIVATE) }
    private val scanner = Executors.newSingleThreadExecutor()
    private var scanTask: Future<*>? = null
    private var scanGeneration = 0
    private var selected: Film? = null
    private var player: ExoPlayer? = null
    private lateinit var library: LinearLayout
    private lateinit var playback: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var playbackTitle: TextView
    private lateinit var playbackError: TextView
    private lateinit var status: TextView
    private lateinit var adapter: FilmAdapter

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isFailure) {
                status.text = "Could not read that folder. Choose another folder."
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
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val root = column().apply { setBackgroundColor(Color.rgb(21, 19, 22)) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val space = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(space.left, space.top, space.right, space.bottom)
            insets
        }
        library = column().apply {
            setPadding(dp(20), dp(18), dp(20), dp(8))
            addView(label("POPCORN  /  ANDROID PREVIEW", 12).apply { setTextColor(Color.rgb(255, 185, 157)) })
            addView(label("Your library", 30))
            status = label("Choose a folder with your own videos.", 15)
            addView(status)
            addView(LinearLayout(this@MainActivity).apply {
                addView(button("Choose folder") { picker.launch(null) })
                addView(button("Refresh") { refresh() })
            })
            adapter = FilmAdapter()
            addView(RecyclerView(this@MainActivity).apply {
                layoutManager = LinearLayoutManager(this@MainActivity)
                adapter = this@MainActivity.adapter
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        playback = column().apply {
            visibility = View.GONE
            addView(button("Back to library") { closeVideo() })
            playbackTitle = label("", 20).apply { setPadding(dp(16), 0, dp(16), dp(8)) }
            addView(playbackTitle)
            playbackError = label("", 16).apply { visibility = View.GONE }
            addView(playbackError)
            playerView = PlayerView(this@MainActivity).apply { setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING) }
            addView(playerView, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(library, LinearLayout.LayoutParams(-1, -1))
        root.addView(playback, LinearLayout.LayoutParams(-1, -1))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeVideo()
        }.also { backHandler = it })
        refresh()
        val uri = savedInstanceState?.getString("playing")
        if (uri != null) {
            selected = Film(Uri.parse(uri), savedInstanceState.getString("title").orEmpty())
            showVideo()
        }
    }

    private lateinit var backHandler: OnBackPressedCallback

    private fun refresh() {
        scanTask?.cancel(true)
        val generation = ++scanGeneration
        val uri = preferences.getString("folder", null)?.let(Uri::parse)
        if (uri == null) {
            status.text = "Choose a folder with your own videos."
            return
        }
        adapter.replace(emptyList())
        status.text = "Scanning your folder…"
        scanTask = scanner.submit {
            val result = runCatching { scan(uri) }
            runOnUiThread {
                if (isDestroyed || generation != scanGeneration) return@runOnUiThread
                result.onSuccess { (films, truncated) ->
                    adapter.replace(films)
                    status.text = when {
                        truncated -> "${films.size} videos found in the first 10,000 entries. Choose a smaller folder for the rest."
                        films.isEmpty() -> "No video files found. Choose another folder or refresh."
                        else -> "${films.size} videos · Stored on your device"
                    }
                }.onFailure {
                    status.text = "Could not scan this folder. Choose it again to restore access."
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
            DocumentsContract.Document.COLUMN_MIME_TYPE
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
                        films += Film(DocumentsContract.buildDocumentUriUsingTree(tree, id), name)
                    }
                }
            }
        }
        return films.sortedBy { it.name.lowercase() } to false
    }

    private fun showVideo() {
        playbackTitle.text = LibraryRules.title(selected?.name.orEmpty())
        playbackError.visibility = View.GONE
        library.visibility = View.GONE
        playback.visibility = View.VISIBLE
        backHandler.isEnabled = true
    }

    private fun startVideo(autoplay: Boolean) {
        val film = selected ?: return
        if (player != null) return
        val next = ExoPlayer.Builder(this).build()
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
        releaseVideo()
        selected = null
        playback.visibility = View.GONE
        library.visibility = View.VISIBLE
        backHandler.isEnabled = false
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
        selected?.let {
            outState.putString("playing", it.uri.toString())
            outState.putString("title", it.name)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        scanTask?.cancel(true)
        scanner.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(value: String, size: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(Color.rgb(245, 235, 237))
    }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { action() }
    }
    private inner class FilmHolder(val row: Button) : RecyclerView.ViewHolder(row)
    private inner class FilmAdapter : RecyclerView.Adapter<FilmHolder>() {
        private var films = emptyList<Film>()
        fun replace(snapshot: List<Film>) {
            films = snapshot
            notifyDataSetChanged()
        }
        override fun getItemCount() = films.size
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) =
            FilmHolder(button("") {}.apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            })
        override fun onBindViewHolder(holder: FilmHolder, position: Int) {
            val film = films[position]
            holder.row.text = LibraryRules.title(film.name)
            holder.row.setOnClickListener {
                selected = film
                showVideo()
                startVideo(autoplay = true)
            }
        }
    }
}
