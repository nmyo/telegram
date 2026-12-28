package org.nerogram.client

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

// One application-owned player. A stopped Activity isn't needed for audio or stream reads.
internal class MediaPlayback(private val app: NeroApp) : Player.Listener {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val dispatcher = java.util.concurrent.Executor { main.post(it) }.asCoroutineDispatcher()
    private val client get() = app.client
    var engine: ExoPlayer? = null
        private set
    var session: MediaSession? = null
        private set
    var key by mutableStateOf<PlaybackKey?>(null)
        private set
    var item: Attachment? = null
        private set
    val active get() = engine?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playerError == null && !failed } == true
    private var task: Job? = null
    var closed: (() -> Unit)? = null
    var failed by mutableStateOf(false)
        private set

    var loop by mutableStateOf(Player.REPEAT_MODE_OFF)
    var playing by mutableStateOf(false)
        private set

    private val positions by lazy { app.getSharedPreferences("playback-positions", 0) }
    private var bookmark: String? = null

    private fun checkpoint() {
        val name = bookmark ?: return
        val player = engine ?: return
        if (player.playbackState == Player.STATE_IDLE || player.playerError != null) return
        val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition.coerceAtLeast(0)
        if (positions.getLong(name, 0) == position) return
        val edit = positions.edit()
        if (position == 0L) edit.remove(name) else edit.putLong(name, position)
        edit.apply()
    }

    fun toggle() {
        val player = engine ?: return
        if (failed || player.playerError != null) key?.let { start(it) }
        else if (active) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }

    fun step(delta: Int) {
        val id = key ?: return
        client.state.value.audioStep(id, delta, loop == Player.REPEAT_MODE_ALL)?.let { start(it) }
    }

    override fun onPlaybackStateChanged(state: Int) {
        val id = key ?: return
        if (state != Player.STATE_ENDED || item?.kind != MediaKind.AUDIO) return
        main.post {
            val player = engine ?: return@post
            if (key != id || player.playbackState != Player.STATE_ENDED || !player.playWhenReady) return@post
            if (loop == Player.REPEAT_MODE_ONE) { player.seekTo(0); player.play() } else step(1)
        }
    }

    fun start(id: PlaybackKey) {
        val screen = client.state.value
        if (!id.valid(screen)) return
        val item = screen.playableMedia(id.account, id.chat, id.message) ?: return
        if (engine == null) {
            val renderers = DefaultRenderersFactory(app).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            engine = ExoPlayer.Builder(app, renderers).build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, app.getSharedPreferences("appearance", 0).getBoolean("audioFocus", true))
                setHandleAudioBecomingNoisy(true)
                addListener(this@MediaPlayback)
            }
            session = MediaSession(app, "Nerogram").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() {
                        engine?.let { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() }
                    }
                    override fun onPause() { engine?.pause() }
                    override fun onSeekTo(pos: Long) { engine?.seekTo(pos) }
                    override fun onStop() { close() }
                    override fun onSkipToNext() { step(1) }
                    override fun onSkipToPrevious() { step(-1) }
                })
                isActive = true
            }
        }
        val player = engine ?: return
        checkpoint()
        bookmark = null
        task?.cancel()
        if (this.item?.kind != item.kind) {
            loop = Player.REPEAT_MODE_OFF
        }
        notified = false
        this.item = item
        session?.setMetadata(android.media.MediaMetadata.Builder()
            .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, item.name.ifBlank { app.ui(if (item.kind == MediaKind.VOICE) "语音" else "音频") })
            .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, item.duration * 1000L).build())
        client.playback(id)
        key = id
        failed = false
        player.stop()
        player.clearMediaItems()
        player.playWhenReady = true
        app.transfers.playback(true)
        task = CoroutineScope(dispatcher).launch {
            val owner = coroutineContext.job
            launch(start = CoroutineStart.UNDISPATCHED) {
                var pinned = false
                client.state.first {
                    if (it.activePlayback == id) pinned = true
                    if (pinned) it.activePlayback != id else !id.valid(it)
                }
                if (isActive && key == id) close()
            }
            try {
                val local = withContext(Dispatchers.IO) {
                    try { MediaProvider.localFile(app, item.path, id.account) } catch (_: java.io.IOException) { null }
                }
                if (!id.valid(client.state.value)) return@launch close()
                player.setWakeMode(if (local == null) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
                val factory = if (local != null) FileDataSource.Factory() else DataSource.Factory {
                    MediaStream(app, client, id, owner)
                }
                val uri = local?.let { Uri.fromFile(it) } ?: Uri.parse("tdmedia://stream/")
                val name = id.resumeKey(item)
                val start = positions.getLong(name, 0).takeIf { it > 0 && (item.duration <= 0 || it < item.duration * 1000L) } ?: 0L
                player.setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(uri)), start)
                bookmark = name
                player.prepare()
                while (isActive) {
                    delay(5000)
                    if (key == id && player.isPlaying) checkpoint()
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true; player.pause(); app.transfers.playback(false) }
            awaitCancellation()
        }
    }

    private var notified = false
    override fun onEvents(player: Player, events: Player.Events) {
        if (player !== engine) return
        if (!notified && item?.kind != MediaKind.VIDEO && player.isPlaying) {
            key?.let { client.openContent(it.chat, it.message) }
            notified = true
        }
        if (!player.isPlaying || events.contains(Player.EVENT_POSITION_DISCONTINUITY)) checkpoint()
        val ended = player.playbackState == Player.STATE_ENDED
        val active = this.active
        playing = active
        // Keep the foreground service through the gap between an ended track and its successor.
        val advancing = ended && player.playWhenReady && item?.kind == MediaKind.AUDIO &&
            (loop != Player.REPEAT_MODE_OFF || key?.let { client.state.value.audioStep(it, 1, false) } != null)
        app.transfers.playback(active || advancing)
        val state = when {
            ended -> PlaybackState.STATE_STOPPED
            !active -> PlaybackState.STATE_PAUSED
            player.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_BUFFERING
        }
        val skip = if (item?.kind == MediaKind.AUDIO) PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L
        session?.setPlaybackState(PlaybackState.Builder().setActions(skip or PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO).setState(state, player.currentPosition, if (player.isPlaying) player.playbackParameters.speed else 0f).build())
    }

    fun close() {
        checkpoint()
        bookmark = null
        client.playback(null)
        playing = false
        item = null
        key = null
        task?.cancel()
        task = null
        val player = engine
        engine = null
        closed?.invoke()
        player?.release()
        session?.release()
        session = null
        app.transfers.playback(false)
    }
}
