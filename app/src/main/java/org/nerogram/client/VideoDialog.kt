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
import java.io.File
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

// Called on the UI thread. The parent job must be cancelled in Activity.onStop.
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
        val path = try {
            MediaProvider.localFile(activity, attachment.path, account)?.path
                ?: client.resolve(account, attachment.fileId, 32)?.let {
                    MediaProvider.localFile(activity, it, account)?.path
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        activity.runOnUiThread {
            if (playback.isActive && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed &&
                client.state.value.current()?.fileId == attachment.fileId) {
                if (path == null) dialog.downloadFailed() else dialog.play(attachment.copy(path = path))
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
    private val surface = PlayerView(host).apply {
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        (videoSurfaceView as? android.view.SurfaceView)?.setSecure(true)
    }
    private val status = TextView(host).apply {
        text = host.ui("下载中…")
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }
    private var engine: ExoPlayer? = null
    init {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val close = Button(host).apply { text = host.ui("关闭"); setOnClickListener { dismiss() } }
        setContentView(FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, MATCH_PARENT, MATCH_PARENT)
            addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            addView(close, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        })
    }
    override fun onStart() {
        super.onStart()
        window?.setLayout(MATCH_PARENT, MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 30) window?.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
    fun downloadFailed() { status.text = host.ui("下载失败") }
    fun play(item: Attachment) {
        val audio = item.kind != MediaKind.VIDEO
        status.text = if (audio) item.name.ifBlank { host.ui("音频") } else ""
        status.translationY = -80 * host.resources.displayMetrics.density
        surface.controllerShowTimeoutMs = if (audio) 0 else 3000
        try {
            val renderers = DefaultRenderersFactory(host).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            val player = ExoPlayer.Builder(host, renderers).build()
            engine = player
            surface.player = player
            player.setAudioAttributes(AudioAttributes.DEFAULT, true)
            player.setHandleAudioBecomingNoisy(true)
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed() }
            })
            val source = ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(MediaItem.fromUri(android.net.Uri.fromFile(File(item.path))))
            player.setMediaSource(source)
            player.prepare()
            player.play()
            surface.showController()
        } catch (_: Exception) { failed() }
    }
    private fun failed() {
        status.text = host.ui("播放失败，文件可能已损坏或不支持此格式")
        surface.visibility = View.GONE
    }
    override fun onStop() {
        surface.player = null
        engine?.release()
        engine = null
        super.onStop()
    }
}
