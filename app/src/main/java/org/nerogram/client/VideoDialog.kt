package org.nerogram.client

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.net.Uri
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
internal fun playVideo(activity: Activity, client: Client, parent: Job, chatId: Long, message: Message) {
    if (!parent.isActive || activity.isFinishing || activity.isDestroyed) return
    val screen = client.state.value
    val account = screen.account
    fun Screen.current() = playableVideo(account, chatId, message.id)
    val video = screen.current()?.takeIf { it.fileId == message.attachment?.fileId } ?: return
    val dialog = VideoDialog(activity)
    val task = CoroutineScope(parent + Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
        // Keep observing after preparation: logout, deletion or an edit can invalidate playback.
        val playback = coroutineContext.job
        launch {
            client.state.first { it.current()?.fileId != video.fileId }
            playback.cancel()
        }
        val path = try {
            MediaProvider.localFile(activity, video.path, account)?.path
                ?: client.resolve(account, video.fileId, 32)?.let {
                    MediaProvider.localFile(activity, it, account)?.path
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        activity.runOnUiThread {
            if (playback.isActive && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed &&
                client.state.value.current()?.fileId == video.fileId) {
                if (path == null) dialog.downloadFailed() else dialog.play(video.copy(path = path))
            } else playback.cancel()
        }
        awaitCancellation()
    }
    dialog.setOnDismissListener { task.cancel() }
    dialog.show()
    task.invokeOnCompletion { activity.runOnUiThread { if (dialog.isShowing) dialog.dismiss() } }
    task.start()
}

internal class VideoDialog(private val host: Activity) :
    Dialog(host, android.R.style.Theme_Material_NoActionBar_Fullscreen) {
    private val player = VideoView(host)
    private val status = TextView(host).apply {
        text = host.ui("下载中…")
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
    }
    private val english = host.ui("视频") == "Video"
    private val toggle = Button(host)
    private val time = TextView(host).apply { setTextColor(Color.WHITE) }
    private val seek = SeekBar(host)
    private val controls = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0x99000000.toInt())
        addView(toggle)
        addView(seek, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(time)
        visibility = View.GONE
    }
    private val close = Button(host).apply {
        text = host.ui("关闭")
        setOnClickListener { dismiss() }
    }
    private var uri: Uri? = null
    private var dragging = false
    private var ended = false
    private val hideControls = Runnable {
        if (!dragging && player.isPlaying) {
            controls.visibility = View.GONE
            close.visibility = View.GONE
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!dragging && !ended) seek.progress = player.currentPosition
            if (player.isPlaying) player.postDelayed(this, 500)
        }
    }

    init {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        player.setSecure(true)
        val frame = FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            // VideoView fits its aspect ratio inside two exact bounds, including upscaling.
            addView(player, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
            addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
            addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            addView(close, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
            setOnClickListener {
                if (controls.visibility == View.VISIBLE) hideControls.run()
                else if (status.visibility == View.GONE) showControls()
            }
            if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                close.setPadding(safe.left, safe.top, safe.right, 0)
                controls.setPadding(safe.left, 0, safe.right, safe.bottom)
                insets
            }
        }
        setContentView(frame)
        toggle.setOnClickListener {
            if (player.isPlaying) player.pause() else {
                if (ended) player.seekTo(0)
                ended = false
                player.start()
            }
            showControls()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                jump(bar.progress)
            }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                time.text = "${clock(value)} / ${clock(bar.max)}"
                if (fromUser && !dragging) jump(value)
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onStart() {
        super.onStart()
        window?.apply {
            setLayout(MATCH_PARENT, MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= 30) {
                insetsController?.apply {
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsets.Type.systemBars())
                }
            } else decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun clock(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

    private fun jump(position: Int) {
        ended = false
        player.seekTo(position)
        showControls()
    }

    private fun showControls() {
        close.visibility = View.VISIBLE
        controls.visibility = View.VISIBLE
        toggle.text = if (player.isPlaying) {
            if (english) "Pause" else "暂停"
        } else host.ui("播放")
        player.removeCallbacks(hideControls)
        player.removeCallbacks(tick)
        if (player.isPlaying) {
            player.postDelayed(hideControls, 3000)
            player.postDelayed(tick, 500)
        }
    }

    fun downloadFailed() {
        status.text = if (english) "Download failed. Close and tap the video again." else "下载失败，请关闭后重新点击视频"
    }

    fun play(video: Attachment) {
        status.text = if (english) "Loading video…" else "正在加载视频…"
        player.setOnPreparedListener { media ->
            if (!isShowing || uri == null) return@setOnPreparedListener
            seek.max = media.duration.coerceAtLeast(0)
            seek.isEnabled = seek.max > 0
            time.text = "${clock(0)} / ${clock(seek.max)}"
            status.visibility = View.GONE
            player.start()
            player.post { if (isShowing && uri != null) showControls() }
        }
        player.setOnCompletionListener {
            if (uri != null) {
                ended = true
                seek.progress = seek.max
                showControls()
            }
        }
        player.setOnErrorListener { _, _, _ ->
            failed()
            true
        }
        try {
            uri = MediaProvider.grant(host, video)
            player.setVideoURI(uri)
        } catch (_: Exception) {
            failed()
        }
    }

    private fun failed() {
        release()
        player.visibility = View.GONE
        controls.visibility = View.GONE
        close.visibility = View.VISIBLE
        status.visibility = View.VISIBLE
        status.text = if (english) "Playback failed. The file may be damaged or unsupported."
            else "播放失败，文件可能已损坏或系统不支持此格式"
    }

    private fun release() {
        player.removeCallbacks(tick)
        player.removeCallbacks(hideControls)
        uri?.let { MediaProvider.release(it) }
        uri = null
        player.stopPlayback()
    }

    override fun onStop() {
        release()
        super.onStop()
    }
}
