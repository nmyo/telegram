package org.nerogram.client

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.ui.PlayerView
import androidx.media3.datasource.DataSource
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

// Called on the UI thread. The parent survives onStop and is cancelled in onDestroy.
internal fun playMedia(activity: Activity, client: Client, parent: Job, chatId: Long, message: Message) {
    if (!parent.isActive || activity.isFinishing || activity.isDestroyed) return
    val screen = client.state.value
    val account = screen.account
    fun Screen.current() = playableMedia(account, chatId, message.id)
    val attachment = screen.current()?.takeIf { it.fileId == message.attachment?.fileId } ?: return
    val dialog = PlaybackDialog(activity)
    val task = CoroutineScope(parent + Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
        // Keep observing after preparation: logout, deletion or an edit can invalidate playback.
        val playback = coroutineContext.job
        launch {
            client.state.first { it.current()?.fileId != attachment.fileId }
            playback.cancel()
        }
        val local = try { MediaProvider.localFile(activity, attachment.path, account) } catch (_: java.io.IOException) { null }
        val key = PlaybackKey(account, chatId, message.id, attachment.fileId)
        val factory = if (local != null) FileDataSource.Factory() else DataSource.Factory {
            MediaStream(activity, client, key, playback)
        }
        val uri = local?.let { android.net.Uri.fromFile(it) } ?: android.net.Uri.parse("tdmedia://stream/")
        activity.runOnUiThread {
            if (playback.isActive && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed &&
                client.state.value.current()?.fileId == attachment.fileId) {
                dialog.play(attachment, factory, uri)
            } else playback.cancel()
        }
        awaitCancellation()
    }
    dialog.setOnDismissListener { task.cancel() }
    dialog.show()
    task.invokeOnCompletion { activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() } }
    task.start()
}

internal class PlaybackDialog(private val host: Activity) :
    Dialog(host, android.R.style.Theme_Material_NoActionBar_Fullscreen) {
    private val transfers = (host.application as NeroApp).transfers
    private val surface = PlayerView(host).apply {
        useController = false
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        (videoSurfaceView as? android.view.SurfaceView)?.setSecure(true)
    }
    private val status = TextView(host).apply {
        text = host.ui("下载中…")
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }
    private var engine: ExoPlayer? = null
    private fun dp(n: Int) = (n * host.resources.displayMetrics.density).toInt()
    private val controls = FrameLayout(host)
    private val toggle = ImageButton(host).apply {
        setBackgroundColor(Color.TRANSPARENT)
        setColorFilter(Color.WHITE)
        setOnClickListener {
            engine?.let { player ->
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0)
                    player.play()
                } else if (player.playWhenReady) player.pause() else player.play()
            }
            showControls()
        }
    }
    private fun time() = TextView(host).apply { textSize = 13f; setTextColor(Color.WHITE) }
    private val elapsed = time()
    private val total = time()
    private val seek = SeekBar(host).apply { max = 10000 }
    private var dragging = false
    private var video = true
    private val hide = Runnable { if (video && !dragging && engine?.isPlaying == true) controls.visibility = View.GONE }
    private fun showControls() {
        controls.visibility = View.VISIBLE
        controls.removeCallbacks(hide)
        controls.postDelayed(hide, 3000)
    }
    private fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
    private val tick = object : Runnable {
        override fun run() {
            val p = engine ?: return
            val length = p.duration.coerceAtLeast(0)
            if (!dragging && controls.visibility == View.VISIBLE) {
                elapsed.text = clock(p.currentPosition)
                total.text = clock(length)
                seek.isEnabled = length > 0 && p.isCurrentMediaItemSeekable
                if (length > 0) {
                    seek.progress = (p.currentPosition * seek.max / length).toInt()
                    seek.secondaryProgress = (p.bufferedPosition * seek.max / length).toInt()
                }
            }
            controls.postDelayed(this, 400)
        }
    }
    init {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val back = ImageButton(host).apply {
            setImageResource(R.drawable.ic_menu_revert)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = host.ui("返回")
            setOnClickListener { dismiss() }
        }
        val bar = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x73000000)
            setPadding(0, 0, dp(12), 0)
            addView(toggle, dp(48), dp(48))
            addView(elapsed)
            addView(seek, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(total)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(v: SeekBar) { dragging = true }
            override fun onProgressChanged(v: SeekBar, progress: Int, user: Boolean) {
                if (user) engine?.let { elapsed.text = clock(it.duration.coerceAtLeast(0) * progress / v.max) }
            }
            override fun onStopTrackingTouch(v: SeekBar) {
                dragging = false
                engine?.let { if (it.duration > 0) it.seekTo(it.duration * v.progress / v.max) }
                showControls()
            }
        })
        controls.addView(back, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START))
        controls.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        // PlayerView fits the video inside its content frame. Follow the actual surface, not the window.
        fun alignBar() {
            val picture = surface.videoSurfaceView ?: return
            if (!video || picture.height <= 0 || surface.height <= 0) return
            val bounds = android.graphics.Rect()
            picture.getDrawingRect(bounds)
            surface.offsetDescendantRectToMyCoords(picture, bounds)
            val params = bar.layoutParams as FrameLayout.LayoutParams
            val offset = (surface.height - bounds.bottom).coerceAtLeast(0)
            if (params.bottomMargin != offset) {
                params.bottomMargin = offset
                bar.layoutParams = params
            }
        }
        val resize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignBar() }
        surface.addOnLayoutChangeListener(resize)
        surface.videoSurfaceView?.addOnLayoutChangeListener(resize)
        surface.setOnClickListener {
            if (controls.visibility == View.VISIBLE && video) controls.visibility = View.GONE else showControls()
        }
        setContentView(FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, MATCH_PARENT, MATCH_PARENT)
            addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            addView(controls, MATCH_PARENT, MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        })
    }
    override fun onStart() {
        super.onStart()
        transfers.playback(this, true)
        window?.setLayout(MATCH_PARENT, MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 30) window?.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
    fun play(item: Attachment, factory: DataSource.Factory, uri: android.net.Uri) {
        val audio = item.kind != MediaKind.VIDEO
        status.text = if (audio) item.name.ifBlank { host.ui("音频") } else ""
        status.translationY = -80 * host.resources.displayMetrics.density
        video = !audio
        try {
            val renderers = DefaultRenderersFactory(host).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            val player = ExoPlayer.Builder(host, renderers).build()
            engine = player
            surface.player = player
            player.setAudioAttributes(AudioAttributes.DEFAULT, true)
            player.setWakeMode(C.WAKE_MODE_LOCAL)
            player.setHandleAudioBecomingNoisy(true)
            player.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                    transfers.playback(this@PlaybackDialog, playing && player.playbackState != Player.STATE_IDLE && isShowing)
                    toggle.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
                    toggle.contentDescription = host.ui(if (playing) "暂停" else "播放")
                    if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || player.playbackState == Player.STATE_ENDED) showControls()
                }
                override fun onPlayerError(error: PlaybackException) { failed() }
            })
            val source = ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(uri))
            player.setMediaSource(source)
            player.prepare()
            player.play()
            showControls()
            controls.post(tick)
        } catch (_: Exception) { failed() }
    }
    private fun failed() {
        transfers.playback(this, false)
        status.text = host.ui("播放失败，文件可能已损坏或不支持此格式")
        surface.visibility = View.GONE
        showControls()
        toggle.visibility = View.GONE
        seek.visibility = View.GONE
    }
    override fun onStop() {
        controls.removeCallbacks(tick)
        controls.removeCallbacks(hide)
        surface.player = null
        engine?.release()
        engine = null
        transfers.playback(this, false)
        super.onStop()
    }
}
