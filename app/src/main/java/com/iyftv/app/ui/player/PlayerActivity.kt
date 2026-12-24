package com.iyftv.app.ui.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.graphics.Color
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.ImageButton
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import com.iyftv.app.IyfTvApp
import com.iyftv.app.data.history.PlayerChoice
import com.iyftv.app.data.history.WatchRecord
import com.iyftv.app.data.model.Stream
import com.iyftv.app.data.model.VideoDetail
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-screen playback of one title. Resumes from the saved position, saves
 * progress while playing, and moves on to the next episode when one ends.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private val app get() = application as IyfTvApp
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private var detail: VideoDetail? = null
    private var episodeIndex = 0
    private var fromStart = false
    private var saveJob: Job? = null
    private var currentStream: Stream? = null
    private val fallbackUrls = ArrayDeque<String>()
    private var refetched = false
    private var onAlternates = false
    private var profiles: StreamPlayer.HeaderProfiles? = null
    private val attempts = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        playerView = PlayerView(this).apply {
            useController = true
            keepScreenOn = true
        }
        styleControls(playerView)
        // The control bar opens with the progress bar focused, so left/right seek straight away.
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            if (visibility == View.VISIBLE) focusProgress()
        })
        setContentView(FrameLayout(this).apply {
            addView(playerView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        })

        val videoKey = intent.getStringExtra(EXTRA_VIDEO) ?: return finish()
        fromStart = intent.getBooleanExtra(EXTRA_FROM_START, false)
        load(videoKey, intent.getStringExtra(EXTRA_EPISODE))
    }

    /** Reads the title and starts the requested (or last watched) episode. */
    private fun load(videoKey: String, requestedEpisode: String?) {
        lifecycleScope.launch {
            try {
                val d = app.source.detail(videoKey)
                if (d.episodes.isEmpty()) error("没有可播放的剧集")
                detail = d
                val record = app.history.get(videoKey)
                val episodeKey = requestedEpisode ?: record?.episodeKey
                episodeIndex = d.episodes.indexOfFirst { it.key == episodeKey }.coerceAtLeast(0)
                val start = record
                    ?.takeIf { !fromStart && it.episodeKey == d.episodes[episodeIndex].key && !it.isFinished }
                    ?.positionMs ?: 0L
                playEpisode(episodeIndex, start)
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private suspend fun playEpisode(index: Int, startMs: Long, retry: Boolean = false) {
        val d = detail ?: return
        val ep = d.episodes[index]
        episodeIndex = index
        if (app.playerChoice.get(d.key) == PlayerChoice.Player.Web) {
            // The video servers refused the app's player for this title before.
            openWebPlayer(startMs)
            return
        }
        val stream = app.source.stream(d.key, ep.key)
        currentStream = stream
        fallbackUrls.clear()
        fallbackUrls.addAll(stream.alternates)
        onAlternates = false
        if (!retry) {
            refetched = false
            attempts.clear()
        }

        // Episodes of one title share headers, so the player is built once.
        val headerProfiles = profiles ?: StreamPlayer.headerProfiles(this, stream.headers).also { profiles = it }
        val p = player ?: StreamPlayer.create(this, app.http, headerProfiles)
            .also { newPlayer ->
                player = newPlayer
                playerView.player = EpisodePlayer(newPlayer)
                newPlayer.addListener(listener)
            }

        p.setMediaItem(StreamPlayer.mediaItem(stream, "${d.title} ${ep.name}"), startMs)
        p.prepare()
        p.playWhenReady = true
        startSaving()
    }

    /** Hands the episode to the website's player; only when it is remembered for the title or picked in [fail]'s dialog. */
    private fun openWebPlayer(position: Long) {
        val d = detail ?: return
        val ep = d.episodes[episodeIndex]
        Log.i("PlayerActivity", "opening the web player for ${d.key} / ${ep.key} at $position")
        app.playerChoice.set(d.key, PlayerChoice.Player.Web)
        startActivity(WebPlayerActivity.intent(this, d.key, ep.key, position, d.title, d.imageUrl, ep.name, null, fromStart && position == 0L))
        finish()
    }

    private var openingBar = false

    /** A remote key while the control bar is hidden opens it on the progress bar (and does nothing else). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val opensBar = event.keyCode in setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        if (opensBar && player != null && (!playerView.isControllerFullyVisible || openingBar)) {
            // A key that leaves touch mode reaches here only as its key-up, so either half opens the bar.
            if (event.action == KeyEvent.ACTION_DOWN || !openingBar) {
                playerView.showController()
                focusProgress()
            }
            openingBar = event.action == KeyEvent.ACTION_DOWN
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Focuses the progress bar now and again once the bar has laid out (the controller may refocus play/pause). */
    private fun focusProgress() {
        val bar = progressBar() ?: return
        bar.requestFocus()
        bar.post { bar.requestFocus() }
        bar.postDelayed({ if (playerView.isControllerFullyVisible && !bar.isFocused && playerView.findFocus() !is DefaultTimeBar) bar.requestFocus() }, 300)
    }

    private fun progressBar(): DefaultTimeBar? = playerView.findViewById(androidx.media3.ui.R.id.exo_progress)

    /**
     * Makes the focused control obvious from across the room: a white frame and a larger
     * size on buttons, and a brighter, framed bar while the progress bar has focus.
     */
    private fun styleControls(root: View) {
        val density = resources.displayMetrics.density
        fun frame() = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                cornerRadius = 8 * density
                setColor(0x1AFFFFFF)
                setStroke((3 * density).toInt(), FRAME_COLOR)
            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        when (root) {
            is DefaultTimeBar -> {
                root.background = frame()
                root.setKeyTimeIncrement(10_000)
                root.setPlayedColor(DIM_COLOR)
                root.setScrubberColor(DIM_COLOR)
                root.setOnFocusChangeListener { _, focused ->
                    val c = if (focused) FOCUS_COLOR else DIM_COLOR
                    root.setPlayedColor(c)
                    root.setScrubberColor(c)
                }
            }
            is ImageButton, is android.widget.Button -> {
                root.background = frame()
                root.setOnFocusChangeListener { v, focused ->
                    val scale = if (focused) 1.3f else 1f
                    v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
                }
            }
            is ViewGroup -> for (i in 0 until root.childCount) styleControls(root.getChildAt(i))
        }
    }

    /** Lets the control bar's previous and next buttons move between the title's episodes. */
    private inner class EpisodePlayer(player: Player) : ForwardingPlayer(player) {
        private fun hasNextEpisode() = detail?.let { episodeIndex + 1 < it.episodes.size } == true

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .addIf(Player.COMMAND_SEEK_TO_NEXT, hasNextEpisode())
            .removeIf(Player.COMMAND_SEEK_TO_NEXT, !hasNextEpisode())
            .build()

        override fun isCommandAvailable(command: Int): Boolean =
            if (command == Player.COMMAND_SEEK_TO_NEXT) hasNextEpisode() else super.isCommandAvailable(command)

        override fun hasNextMediaItem() = hasNextEpisode()

        override fun seekToNext() {
            if (hasNextEpisode()) switchEpisode(1)
        }

        override fun seekToPrevious() {
            if (episodeIndex > 0 && currentPosition < 3_000) switchEpisode(-1) else seekTo(0)
        }
    }

    private fun switchEpisode(step: Int) {
        save()
        lifecycleScope.launch { runCatching { playEpisode(episodeIndex + step, 0) }.onFailure { fail(it) } }
    }

    /** The episode being played, and the player the control bar drives; for tests. */
    val currentEpisode get() = episodeIndex
    val controlsPlayer: Player? get() = playerView.player
    val shownFailure: AlertDialog? get() = failureDialog?.takeIf { it.isShowing }
    fun hideControls() = playerView.hideController()
    val focusedControl: View? get() = playerView.findFocus()
    val progressBarView: View? get() = progressBar()
    val progressBarState: String get() = progressBar()?.let {
        "shown=${it.isShown} vis=${it.visibility} focusable=${it.isFocusable} enabled=${it.isEnabled} w=${it.width} " +
            "touchMode=${it.isInTouchMode} fullyVisible=${playerView.isControllerFullyVisible}"
    } ?: "no progress bar"

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) {
                profiles?.keep()
                detail?.let { app.playerChoice.set(it.key, PlayerChoice.Player.App) }
            }
            if (state == Player.STATE_ENDED) {
                save()
                val d = detail ?: return
                if (episodeIndex + 1 < d.episodes.size) {
                    lifecycleScope.launch { runCatching { playEpisode(episodeIndex + 1, 0) }.onFailure { fail(it) } }
                } else {
                    finish()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w("PlayerActivity", "playback error ${StreamPlayer.describe(error)}")
            val p = player
            val stream = currentStream
            val position = p?.currentPosition ?: 0L
            // Network and stream-format errors: try the episode's other URLs, then a freshly
            // requested one (stream links are signed and short-lived), before giving up.
            val headerProfiles = profiles
            val status = StreamPlayer.httpStatus(error)
            attempts += "${Uri.parse(p?.currentMediaItem?.localConfiguration?.uri?.toString() ?: "").host} ${headerProfiles?.name}: ${status ?: error.errorCodeName}"
            if (status == 429 || StreamPlayer.isRateLimited(error)) {
                // The site is limiting this connection for sending too many requests: every
                // further try (here or in the web player) only keeps the block going.
                fail(error, note = "网站暂时限制了这个网络的访问（请求过多）。请过一段时间再试。", position = position)
                return
            }
            if (attempts.size >= MAX_ATTEMPTS && p != null && error.errorCode in 2000..3999) {
                // Each try is a request to the video servers, and a burst of them gets the
                // connection blocked; after a few, stop and ask.
                fail(error, position = position)
                return
            }
            if (p != null && stream != null && headerProfiles != null && error.errorCode in 2000..3999) {
                // Refused (403): same link, different request headers; on the first link only,
                // to keep the number of requests down.
                if (status == 403 && !onAlternates && headerProfiles.next()) {
                    p.prepare()
                    return
                }
                val next = fallbackUrls.removeFirstOrNull()
                if (next != null) {
                    onAlternates = true
                    headerProfiles.reset()
                    p.setMediaItem(StreamPlayer.mediaItem(stream.copy(url = next)), position)
                    p.prepare()
                    return
                }
                if (!refetched) {
                    refetched = true
                    headerProfiles.reset()
                    // With the site's keys read afresh, in case the old ones are what the server refused.
                    lifecycleScope.launch {
                        runCatching {
                            runCatching { app.source.refresh() }
                            playEpisode(episodeIndex, position, retry = true)
                        }.onFailure { fail(it) }
                    }
                    return
                }
                // Every link and request style failed: ask what to do (J chooses when to use
                // the website's player).
                fail(error, position = position)
                return
            }
            fail(error, position = position)
        }
    }

    private fun startSaving() {
        saveJob?.cancel()
        saveJob = lifecycleScope.launch {
            while (isActive) {
                delay(10_000)
                if (player?.isPlaying == true) save()
            }
        }
    }

    private fun save() {
        val p = player ?: return
        val d = detail ?: return
        val ep = d.episodes.getOrNull(episodeIndex) ?: return
        val duration = p.duration.takeIf { it > 0 } ?: 0L
        val position = if (p.playbackState == Player.STATE_ENDED) duration else p.currentPosition
        if (position <= 0 && duration <= 0) return
        val record = WatchRecord(
            videoKey = d.key,
            title = d.title,
            imageUrl = d.imageUrl,
            episodeKey = ep.key,
            episodeName = ep.name,
            positionMs = position,
            durationMs = duration,
            updatedAt = System.currentTimeMillis(),
        ).pastFinished(d.episodes)
        lifecycleScope.launch { app.history.upsert(record) }
    }

    private var failureDialog: AlertDialog? = null

    /**
     * Shows what went wrong and lets J choose: 重试 (ask the site afresh and play again),
     * 退出播放, or 用web player播放 (the website's own player, remembered for the title).
     */
    private fun fail(e: Throwable, note: String? = null, position: Long = player?.currentPosition ?: 0L) {
        Log.w("PlayerActivity", "playback failed", e)
        if (isFinishing || isDestroyed) return
        player?.stop()
        val details = StreamPlayer.httpDetails(e)
        val tried = attempts.takeIf { it.size > 1 }?.joinToString("\n", prefix = "尝试过：\n")
        val message = listOfNotNull(note, StreamPlayer.describe(e), details, tried).joinToString("\n\n")
        failureDialog?.dismiss()
        val canUseWeb = detail?.episodes?.isNotEmpty() == true
        failureDialog = AlertDialog.Builder(this)
            .setTitle("播放失败")
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("重试") { _, _ -> retry(position) }
            .setNegativeButton("退出播放") { _, _ -> finish() }
            .apply { if (canUseWeb) setNeutralButton("用web player播放") { _, _ -> openWebPlayer(position) } }
            .create()
            .also { dialog ->
                dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus() }
                dialog.show()
            }
    }

    /** Plays the episode again from [position], with the site's keys and links fetched afresh. */
    private fun retry(position: Long) {
        Log.i("PlayerActivity", "retry at $position")
        failureDialog = null
        attempts.clear()
        refetched = false
        profiles?.reset()
        val d = detail
        if (d == null) {
            intent.getStringExtra(EXTRA_VIDEO)?.let { load(it, intent.getStringExtra(EXTRA_EPISODE)) } ?: finish()
            return
        }
        lifecycleScope.launch {
            runCatching {
                runCatching { app.source.refresh() }
                playEpisode(episodeIndex, position)
            }.onFailure { fail(it, position = position) }
        }
    }

    override fun onStart() {
        super.onStart()
        player?.playWhenReady = true
    }

    override fun onStop() {
        save()
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        failureDialog?.dismiss()
        saveJob?.cancel()
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val FOCUS_COLOR = Color.WHITE
        private const val DIM_COLOR = 0xFFB0B0B0.toInt()
        /** White at 50% opacity: visible on any picture without being glaring. */
        private const val FRAME_COLOR = 0x80FFFFFF.toInt()
        /** Video requests one episode may make before handing over to the website's player. */
        const val MAX_ATTEMPTS = 10
        private const val EXTRA_VIDEO = "video"
        private const val EXTRA_EPISODE = "episode"
        private const val EXTRA_FROM_START = "from_start"

        /** [fromStart] plays the episode from the beginning even when it was watched part way. */
        fun intent(context: Context, videoKey: String, episodeKey: String?, fromStart: Boolean = false) =
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_VIDEO, videoKey)
                .putExtra(EXTRA_EPISODE, episodeKey)
                .putExtra(EXTRA_FROM_START, fromStart)
    }
}
