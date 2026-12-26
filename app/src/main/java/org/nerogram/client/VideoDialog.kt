package org.nerogram.client

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.util.Rational
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import kotlin.math.abs

internal fun playMedia(activity: Activity, client: Client, chatId: Long, message: Message) {
    val key = PlaybackKey(client.state.value.account, chatId, message.id, message.attachment?.fileId ?: return)
    if (!key.valid(client.state.value)) return
    val playback = (activity.application as NeroApp).transfers.player
    try {
        playback.start(key)
        activity.startActivity(Intent(activity, PlaybackActivity::class.java))
    } catch (_: Exception) {
        playback.close()
        Toast.makeText(activity, activity.ui("播放失败，文件可能已损坏或不支持此格式"), Toast.LENGTH_SHORT).show()
    }
}

class PlaybackActivity : Activity() {
    private val playback get() = (application as NeroApp).transfers.player
    private val client get() = (application as NeroApp).client
    private var content: Content? = null
    private var stopped = false
    private var leftPip = false
    private val closeView: () -> Unit = {
        playback.closed = null
        content?.detach()
        finish()
    }
    private val supportsPip get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    private fun params(): PictureInPictureParams {
        val size = playback.engine?.videoSize
        val ratio = if (size != null && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16f / 9
        return PictureInPictureParams.Builder().apply {
            setAspectRatio(Rational((ratio.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000))
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(content?.video == true && playback.active)
        }.build()
    }
    private fun updatePip() {
        if (supportsPip && !isFinishing) runCatching { setPictureInPictureParams(params()) }
    }
    private fun pip() {
        if (!supportsPip || isInPictureInPictureMode || isFinishing || content?.video != true) return
        runCatching { enterPictureInPictureMode(params()) }
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && playback.active) pip()
    }
    private fun closeFromPip() {
        if (playback.closed === closeView) playback.close()
        if (!isFinishing) finish()
    }
    override fun onPictureInPictureModeChanged(active: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(active, config)
        if (active) {
            leftPip = false
            content?.mode(true)
            return
        }
        if (isFinishing) return
        // Closing the PiP window can leave the stopped activity alive in the task. Expanding
        // PiP resumes the activity instead, so only bind the existing view in that case.
        leftPip = true
        content?.mode(false)
        if (stopped) closeFromPip() else content?.bind()
    }
    override fun onResume() {
        super.onResume()
        leftPip = false
    }
    private fun leavePlayer() {
        if (playback.active && content?.video == true && supportsPip && !isInPictureInPictureMode &&
            runCatching { enterPictureInPictureMode(params()) }.getOrDefault(false)) return
        if (playback.active && playback.closed === closeView) playback.closed = null
        finish()
    }
    @Deprecated("Legacy Android back navigation")
    override fun onBackPressed() = leavePlayer()
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        if (playback.key == null) return finish()
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leavePlayer() }
        content = Content(this)
        playback.closed = closeView
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        content?.bind()
    }
    override fun onStart() {
        super.onStart()
        stopped = false
        if (playback.key == null) return finish()
        (application as NeroApp).foreground()
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
        content?.bind()
    }
    override fun onStop() {
        stopped = true
        content?.detach()
        if (leftPip && !isFinishing && playback.closed === closeView) {
            playback.close()
            finish()
        }
        (application as NeroApp).notices.stop()
        super.onStop()
    }
    override fun onDestroy() {
        if (playback.closed === closeView) {
            playback.closed = null
            if (isFinishing) playback.close()
        }
        super.onDestroy()
    }

    private inner class Content(private val host: Activity) : Player.Listener {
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
        private val engine get() = playback.engine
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
        var video = true
        private val hide = Runnable { if (video && !dragging && engine?.isPlaying == true) controls.visibility = View.GONE }
        private fun showControls() {
            controls.visibility = View.VISIBLE
            controls.removeCallbacks(hide)
            if (!isInPictureInPictureMode) controls.postDelayed(hide, 3000)
        }
        private fun clock(ms: Long): String {
            val s = ms.coerceAtLeast(0) / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
        private val tick = object : Runnable {
            override fun run() {
                val p = engine ?: return
                if (playback.failed || p.playerError != null) {
                    status.text = host.ui("播放失败，文件可能已损坏或不支持此格式")
                    toggle.visibility = View.GONE
                    seek.visibility = View.GONE
                    return
                }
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
        private val pipButton = ImageButton(host).apply {
            setImageResource(R.drawable.ic_pip)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "画中画"
            setOnClickListener { pip() }
        }
        private var bound = false
        val root: View
        init {
            host.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val back = ImageButton(host).apply {
                setImageResource(R.drawable.ic_menu_revert)
                setColorFilter(Color.WHITE)
                setBackgroundColor(Color.TRANSPARENT)
                contentDescription = host.ui("返回")
                setOnClickListener { leavePlayer() }
            }
            controls.addView(pipButton, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END))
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
            var x = 0f
            var y = 0f
            surface.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { x = e.x; y = e.y }
                    MotionEvent.ACTION_UP -> {
                        val dx = e.x - x
                        val dy = e.y - y
                        if (video && abs(dx) > dp(64) && abs(dx) > 1.5f * abs(dy)) {
                            val target = playback.key?.let { client.state.value.adjacentVideo(it, dx < 0) }
                            if (target != null) {
                                val id = playback.key ?: return@setOnTouchListener true
                                playback.start(id.copy(message = target.id, fileId = target.attachment!!.fileId))
                                bind()
                            } else Toast.makeText(host, if (dx < 0) "没有下一个视频" else "没有上一个视频", Toast.LENGTH_SHORT).show()
                        } else if (abs(dx) < dp(12) && abs(dy) < dp(12)) v.performClick()
                    }
                }
                true
            }
            root = FrameLayout(host).apply {
                setBackgroundColor(Color.BLACK)
                addView(surface, MATCH_PARENT, MATCH_PARENT)
                addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
                addView(controls, MATCH_PARENT, MATCH_PARENT)
                if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                    val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                    insets
                }
            }
            setContentView(root)
        }
        fun mode(small: Boolean) {
            if (small) controls.visibility = View.GONE else showControls()
        }
        fun bind() {
            val item = playback.item ?: return finish()
            video = item.kind == MediaKind.VIDEO
            pipButton.visibility = if (video && supportsPip) View.VISIBLE else View.GONE
            status.text = if (video) "" else item.name.ifBlank { host.ui("音频") }
            status.translationY = -dp(80).toFloat()
            toggle.visibility = View.VISIBLE
            seek.visibility = View.VISIBLE
            seek.progress = 0
            seek.secondaryProgress = 0
            if (!bound) {
                surface.player = engine
                engine?.addListener(this)
                bound = true
            }
            updateButton()
            updatePip()
            mode(isInPictureInPictureMode)
            controls.removeCallbacks(tick)
            controls.post(tick)
        }
        private fun updateButton() {
            val p = engine ?: return
            val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED
            toggle.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            toggle.contentDescription = host.ui(if (playing) "暂停" else "播放")
        }
        override fun onEvents(player: Player, events: Player.Events) {
            updateButton()
            if (events.contains(Player.EVENT_VIDEO_SIZE_CHANGED) || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) updatePip()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || player.playbackState == Player.STATE_ENDED) showControls()
        }
        fun detach() {
            controls.removeCallbacks(tick)
            controls.removeCallbacks(hide)
            if (bound) {
                engine?.removeListener(this)
                bound = false
            }
            surface.player = null
        }
    }
}
