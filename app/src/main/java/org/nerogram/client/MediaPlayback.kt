package org.nerogram.client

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
    var key: PlaybackKey? = null
        private set
    var item: Attachment? = null
        private set
    val active get() = engine?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playerError == null && !failed } == true
    private var task: Job? = null
    var closed: (() -> Unit)? = null
    var failed = false
        private set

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
                })
                isActive = true
            }
        }
        val player = engine ?: return
        task?.cancel()
        this.item = item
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
                player.setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(uri)))
                player.prepare()
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true; player.pause(); app.transfers.playback(false) }
            awaitCancellation()
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (player !== engine) return
        val ended = player.playbackState == Player.STATE_ENDED
        val active = this.active
        app.transfers.playback(active)
        val state = when {
            ended -> PlaybackState.STATE_STOPPED
            !active -> PlaybackState.STATE_PAUSED
            player.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_BUFFERING
        }
        session?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO).setState(state, player.currentPosition, if (player.isPlaying) 1f else 0f).build())
    }

    fun close() {
        client.playback(null)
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
