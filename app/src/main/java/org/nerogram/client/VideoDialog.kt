package org.nerogram.client

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.PictureInPictureParams
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.Rational
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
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

internal fun viewPhoto(activity: Activity, client: Client, chatId: Long, message: Message) {
    val key = PlaybackKey(client.state.value.account, chatId, message.id, message.attachment?.fileId ?: return)
    if (!key.validVisual(client.state.value)) return
    activity.startActivity(Intent(activity, PlaybackActivity::class.java)
        .putExtra(PlaybackActivity.EXTRA_PHOTO, true)
        .putExtra(PlaybackActivity.EXTRA_ACCOUNT, key.account)
        .putExtra(PlaybackActivity.EXTRA_CHAT, key.chat)
        .putExtra(PlaybackActivity.EXTRA_MESSAGE, key.message)
        .putExtra(PlaybackActivity.EXTRA_FILE, key.fileId))
}

internal fun viewMedia(activity: Activity, client: Client, chatId: Long, message: Message) {
    if (message.attachment?.kind == MediaKind.PHOTO) viewPhoto(activity, client, chatId, message)
    else playMedia(activity, client, chatId, message)
}

class PlaybackActivity : Activity() {
    companion object {
        internal const val EXTRA_PHOTO = "photo"
        internal const val EXTRA_ACCOUNT = "account"
        internal const val EXTRA_CHAT = "chat"
        internal const val EXTRA_MESSAGE = "message"
        internal const val EXTRA_FILE = "file"
    }
    private val playback get() = (application as NeroApp).transfers.player
    private val client get() = (application as NeroApp).client
    private var content: Content? = null
    private var photoKey: PlaybackKey? = null
    private var pictures: Pictures? = null
    private var stopped = false
    private var leftPip = false
    private fun photos() = pictures ?: Pictures(client).also { pictures = it }
    private fun isPhotoIntent(intent: Intent?) = intent?.getBooleanExtra(EXTRA_PHOTO, false) == true
    private fun photoFrom(intent: Intent?): PlaybackKey? {
        if (!isPhotoIntent(intent)) return null
        val from = intent ?: return null
        val key = PlaybackKey(from.getIntExtra(EXTRA_ACCOUNT, -1),
            from.getLongExtra(EXTRA_CHAT, 0L), from.getLongExtra(EXTRA_MESSAGE, 0L),
            from.getIntExtra(EXTRA_FILE, 0))
        return key.takeIf { it.validVisual(client.state.value) }
    }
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
    private fun showPhoto(key: PlaybackKey) {
        if (!key.validVisual(client.state.value)) return
        if (playback.closed === closeView) {
            playback.closed = null
            content?.detach()
            playback.close()
        }
        photoKey = key
        content?.bind()
    }
    private fun showVideo(key: PlaybackKey) {
        photoKey = null
        playback.start(key)
        if (playback.key != key) {
            content?.bind()
            return
        }
        playback.closed = closeView
        content?.bind()
    }
    private fun leavePlayer() {
        // Back exits a video to the chat instead of shrinking it into PiP.
        if (photoKey == null && playback.closed === closeView &&
            (content?.video == true || playback.item?.kind == MediaKind.VIDEO)) {
            playback.close()
            return
        }
        if (playback.active && playback.closed === closeView) playback.closed = null
        finish()
    }
    @Deprecated("Legacy Android back navigation")
    override fun onBackPressed() = leavePlayer()
    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leavePlayer() }
        if (isPhotoIntent(intent)) {
            photoKey = photoFrom(intent) ?: return finish()
        } else {
            if (playback.key == null) return finish()
            playback.closed = closeView
        }
        content = Content(this)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isPhotoIntent(intent)) {
            val photo = photoFrom(intent)
            if (photo == null) finish() else showPhoto(photo)
            return
        }
        photoKey = null
        if (playback.key == null) return finish()
        playback.closed = closeView
        content?.bind()
    }
    override fun onStart() {
        super.onStart()
        stopped = false
        if (photoKey == null && playback.key == null) return finish()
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
        pictures?.clear()
        pictures = null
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
            setBackgroundColor(Color.BLACK)
        }
        private val poster = ImageView(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        private val picture = photos().Picture(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            contentDescription = host.ui("图片")
            setOnClickListener { toggleControls() }
        }
        private val status = TextView(host).apply {
            text = host.ui("下载中…")
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        private fun dp(n: Int) = (n * host.resources.displayMetrics.density).toInt()
        private val engine get() = playback.engine
        private val peek = photos().Picture(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        private val previewPlay = ImageView(host).apply {
            setImageResource(R.drawable.ic_player_play)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            visibility = View.GONE
        }
        private val previewLayer = FrameLayout(host).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            addView(peek, MATCH_PARENT, MATCH_PARENT)
            addView(previewPlay, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        }
        private var adKey: PlaybackKey? = null
        private var adData: VideoAdvertisements? = null
        private var adIndex = 0
        private var adCurrent: VideoAdvertisement? = null
        private val adTitle = TextView(host).apply { textSize = 14f; setTextColor(Color.WHITE); setSingleLine() }
        private val adText = TextView(host).apply { textSize = 12f; setTextColor(0xd9ffffff.toInt()); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        private val adSponsor = TextView(host).apply { textSize = 11f; setTextColor(0xb3ffffff.toInt()); setSingleLine() }
        private val adReport = TextView(host).apply {
            text = host.ui("举报"); textSize = 12f; setTextColor(Color.WHITE); setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { adCurrent?.let { reportVideoAd(it) } }
        }
        private val adClose = TextView(host).apply {
            text = host.ui("关闭"); textSize = 12f; setTextColor(Color.WHITE); setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { v -> if (v.isEnabled) hideAd() }
        }
        private val adBox = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xcc000000.toInt()); cornerRadius = dp(10).toFloat() }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            addView(LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(adTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(adReport)
                addView(adClose)
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(adSponsor, MATCH_PARENT, WRAP_CONTENT)
            addView(adText, MATCH_PARENT, WRAP_CONTENT)
            setOnClickListener { adCurrent?.let { ad ->
                client.clickVideoAd(ad.uniqueId, ad.sponsorUrl)
                if (ad.sponsorUrl.isNotBlank()) runCatching {
                    host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.sponsorUrl)).addCategory(Intent.CATEGORY_BROWSABLE))
                }.onFailure { Toast.makeText(host, host.ui("无法打开链接"), Toast.LENGTH_SHORT).show() }
            } }
        }
        private val adView = Runnable { showAd() }
        private val adNext = Runnable { if (adKey != null) showAd() }
        private val adHide = Runnable { hideAd() }
        private val adViewed = Runnable { adCurrent?.let { if (adKey != null) client.viewVideoAd(it.uniqueId) } }
        private val adUnlock = Runnable { adClose.isEnabled = true; adClose.alpha = 1f }
        private fun clearAds() {
            adKey = null; adData = null; adIndex = 0; adCurrent = null
            controls.removeCallbacks(adView); controls.removeCallbacks(adNext)
            controls.removeCallbacks(adHide); controls.removeCallbacks(adViewed); controls.removeCallbacks(adUnlock)
            adBox.visibility = View.GONE
        }
        private fun loadVideoAds(key: PlaybackKey) {
            clearAds(); adKey = key
            client.videoAds(key.chat, key.message) { data ->
                host.runOnUiThread {
                    if (adKey != key || data.items.isEmpty() || isFinishing) return@runOnUiThread
                    adData = data; adIndex = 0
                    controls.postDelayed(adView, data.startDelay.coerceAtLeast(0) * 1000L)
                }
            }
        }
        private fun showAd() {
            val data = adData ?: return
            if (adKey == null || adIndex >= data.items.size) { adCurrent = null; adBox.visibility = View.GONE; return }
            val ad = data.items[adIndex]; adCurrent = ad
            adTitle.text = ad.title.ifBlank { host.ui("赞助") }
            adText.text = listOf(ad.text, ad.additionalInfo).filter { it.isNotBlank() }.joinToString("\n")
            adSponsor.text = listOf(host.ui("赞助"), ad.sponsorName).filter { it.isNotBlank() }.joinToString(" · ")
            adReport.visibility = if (ad.canBeReported) View.VISIBLE else View.GONE
            adClose.isEnabled = ad.minDuration <= 0
            adClose.alpha = if (ad.minDuration <= 0) 1f else 0.35f
            adBox.visibility = View.VISIBLE
            controls.removeCallbacks(adViewed); controls.removeCallbacks(adHide); controls.removeCallbacks(adUnlock)
            val minMs = ad.minDuration.coerceAtLeast(0) * 1000L
            val maxSeconds = ad.maxDuration.takeIf { it > 0 } ?: 30
            controls.postDelayed(adViewed, minOf(minMs, maxSeconds * 1000L))
            controls.postDelayed(adUnlock, minMs)
            controls.postDelayed(adHide, maxSeconds * 1000L)
        }
        private fun hideAd() {
            if (adCurrent == null && adBox.visibility != View.VISIBLE) return
            controls.removeCallbacks(adViewed); controls.removeCallbacks(adHide); controls.removeCallbacks(adUnlock)
            adCurrent = null; adBox.visibility = View.GONE
            val data = adData ?: return
            if (adKey == null) return
            adIndex++
            if (adIndex < data.items.size) controls.postDelayed(adNext, data.betweenDelay.coerceAtLeast(0) * 1000L)
        }
        private fun reportVideoAd(ad: VideoAdvertisement) {
            val key = adKey ?: return
            fun send(option: String) {
                client.reportAd(2, key.chat, key.message, ad.uniqueId, option) { result ->
                    host.runOnUiThread {
                        when (result.type) {
                            "reportSponsoredResultOk" -> Toast.makeText(host, host.ui("已提交举报"), Toast.LENGTH_SHORT).show()
                            "reportSponsoredResultOptionRequired" -> {
                                val opts = result.optJSONArray("options") ?: return@runOnUiThread
                                val labels = mutableListOf<String>(); val ids = mutableListOf<String>()
                                for (i in 0 until opts.length()) {
                                    val o = opts.optJSONObject(i) ?: continue
                                    labels.add(o.optString("text")); ids.add(o.optString("id"))
                                }
                                if (labels.isNotEmpty() && !host.isFinishing) AlertDialog.Builder(host)
                                    .setTitle(result.optString("title").ifBlank { host.ui("举报广告") })
                                    .setItems(labels.toTypedArray()) { _, i -> send(ids[i]) }
                                    .setNegativeButton(host.ui("取消"), null).show()
                            }
                            "reportSponsoredResultFailed" -> Toast.makeText(host, host.ui("广告已过期或不存在"), Toast.LENGTH_SHORT).show()
                            else -> Toast.makeText(host, result.errorMessage() ?: host.ui("举报失败"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            send("")
        }
        private fun iconButton(icon: Int, description: String) = ImageButton(host).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = description
            background = null
        }
        private val controls = FrameLayout(host)
        private fun togglePlayback() {
            engine?.let { player ->
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0)
                    player.play()
                } else if (player.playWhenReady) player.pause() else player.play()
            }
            if (video || photoKey != null) showControls()
        }
        private val toggle = iconButton(R.drawable.ic_player_play, host.ui("播放")).apply {
            setOnClickListener { togglePlayback() }
        }
        private val audioToggle = iconButton(R.drawable.ic_player_play, host.ui("播放")).apply {
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setOnClickListener { togglePlayback() }
            visibility = View.GONE
        }
        private fun skip(ms: Long) {
            val p = engine ?: return
            val length = p.duration.takeIf { it > 0 }
            val target = (p.currentPosition + ms).coerceAtLeast(0L).let { if (length != null) it.coerceAtMost(length) else it }
            if (length == null && ms > 0) return
            p.seekTo(target)
            elapsed.text = clock(target)
            showControls()
        }
        private fun skipLabel(text: String, description: String, delta: Long) = TextView(host).apply {
            this.text = text
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = description
            background = null
            setOnClickListener { skip(delta) }
        }
        private val rewind = skipLabel("-10s", host.ui("快退 10 秒"), -10_000L)
        private val forward = skipLabel("+10s", host.ui("快进 10 秒"), 10_000L)
        private fun time() = TextView(host).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            fontFeatureSettings = "tnum"
            minWidth = dp(38)
        }
        private val elapsed = time().apply { setPadding(0, 0, dp(4), 0) }
        private val total = time().apply { setPadding(dp(4), 0, 0, 0) }
        private val seek = SeekBar(host).apply {
            max = 10000
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0x66ffffff)
            secondaryProgressTintList = ColorStateList.valueOf(0x99ffffff.toInt())
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
        }
        private val controlRow = LinearLayout(host).apply {
            gravity = Gravity.CENTER
            addView(rewind, WRAP_CONTENT, dp(40))
            addView(toggle, dp(44), dp(44))
            addView(forward, WRAP_CONTENT, dp(40))
        }
        private val progressRow = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(elapsed)
            addView(seek, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(total)
        }
        private val bar = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0xb3000000.toInt())
            )
            setPadding(dp(8), dp(4), dp(12), dp(4))
            addView(controlRow, MATCH_PARENT, WRAP_CONTENT)
            addView(progressRow, MATCH_PARENT, WRAP_CONTENT)
        }
        private val audioTitle = TextView(host).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        private val audioSeek = SeekBar(host).apply {
            max = 10000
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0x66ffffff)
            secondaryProgressTintList = ColorStateList.valueOf(0x99ffffff.toInt())
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
        }
        private val audioElapsed = time()
        private val audioTotal = time()
        private val audioPanel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xb3000000.toInt(), 0x00000000)
            )
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(audioTitle)
            addView(audioSeek, MATCH_PARENT, dp(36))
            addView(LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(audioElapsed)
                addView(View(host), LinearLayout.LayoutParams(0, 1, 1f))
                addView(audioTotal)
            }, MATCH_PARENT, WRAP_CONTENT)
            visibility = View.GONE
        }
        private var audioDragging = false
        private var dragging = false
        var video = true
        private var swiping = false
        private var gestureCancelled = false
        private var swipeTarget: PlaybackKey? = null
        private var swipeDirection = 0
        private var swipeWidth = 1
        private var downX = 0f
        private var downY = 0f
        private var lastOffset = 0f
        private var swipeControlsShown = true
        private var velocity: VelocityTracker? = null
        private var swipeAnimator: ValueAnimator? = null
        private var pendingPlaceholder: Bitmap? = null
        private var posterFading = false
        private val swipeSlop = ViewConfiguration.get(host).scaledTouchSlop
        private val hide = Runnable {
            if (swiping || swipeAnimator != null || dragging || controls.visibility != View.VISIBLE ||
                isInPictureInPictureMode) return@Runnable
            if (video) {
                if (engine?.isPlaying == true) fadeControlsOut()
            } else if (photoKey != null) {
                fadeControlsOut()
            }
        }
        private fun showControls() {
            if (isInPictureInPictureMode) {
                controls.visibility = View.GONE
                return
            }
            controls.animate().cancel()
            controls.alpha = 1f
            controls.visibility = View.VISIBLE
            controls.removeCallbacks(hide)
            controls.postDelayed(hide, 3000)
        }
        private fun fadeControlsOut() {
            controls.removeCallbacks(hide)
            controls.animate().cancel()
            if (!host.motionEnabled()) {
                controls.visibility = View.GONE
                controls.alpha = 1f
                return
            }
            controls.animate().alpha(0f).setDuration(150).setInterpolator(DecelerateInterpolator()).withEndAction {
                if (!swiping && controls.visibility == View.VISIBLE && controls.alpha <= 0.05f) {
                    controls.visibility = View.GONE
                }
                controls.alpha = 1f
            }.start()
        }
        private fun toggleControls() {
            if (controls.visibility == View.VISIBLE && controls.alpha > 0.5f) {
                controls.removeCallbacks(hide)
                fadeControlsOut()
            } else {
                showControls()
            }
        }
        private fun preparePreview(attachment: Attachment) {
            val thumb = attachment.previewId.takeIf { it > 0 }
                ?: if (attachment.kind == MediaKind.PHOTO) attachment.fileId else 0
            peek.bind(thumb, 640)
            previewPlay.visibility = if (attachment.kind == MediaKind.VIDEO) View.VISIBLE else View.GONE
        }
        private fun clearSwipe() {
            val animator = swipeAnimator
            swipeAnimator = null
            animator?.cancel()
            velocity?.recycle()
            velocity = null
            swiping = false
            gestureCancelled = false
            swipeTarget = null
            swipeDirection = 0
            lastOffset = 0f
            surface.translationX = 0f
            picture.translationX = 0f
            previewLayer.animate().cancel()
            previewLayer.visibility = View.GONE
            previewLayer.translationX = 0f
            peek.bind(0, 640)
        }
        private fun dismissPosterImmediate() {
            poster.animate().cancel()
            posterFading = false
            poster.visibility = View.GONE
            poster.setImageDrawable(null)
            poster.alpha = 1f
        }
        private fun dismissPoster() {
            if (poster.visibility != View.VISIBLE || posterFading) return
            posterFading = true
            poster.animate().cancel()
            if (!host.motionEnabled()) {
                dismissPosterImmediate()
                return
            }
            poster.animate().alpha(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).withEndAction {
                posterFading = false
                if (poster.alpha <= 0.05f) {
                    poster.visibility = View.GONE
                    poster.setImageDrawable(null)
                }
                poster.alpha = 1f
            }.start()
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
                    status.translationY = 0f
                    status.visibility = View.VISIBLE
                    toggle.visibility = View.GONE
                    seek.visibility = View.GONE
                    rewind.visibility = View.GONE
                    forward.visibility = View.GONE
                    bar.visibility = View.GONE
                    audioToggle.visibility = View.GONE
                    audioPanel.visibility = View.GONE
                    dismissPosterImmediate()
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
                if (!audioDragging && length > 0) {
                    audioElapsed.text = clock(p.currentPosition)
                    audioTotal.text = clock(length)
                    audioSeek.isEnabled = p.isCurrentMediaItemSeekable
                    audioSeek.progress = (p.currentPosition * audioSeek.max / length).toInt()
                    audioSeek.secondaryProgress = (p.bufferedPosition * audioSeek.max / length).toInt()
                }
                controls.postDelayed(this, 400)
            }
        }
        private val pipButton = iconButton(R.drawable.ic_player_pip, host.ui("画中画")).apply {
            setOnClickListener { pip() }
        }
        private var bound = false
        val root: View
        init {
            host.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val back = iconButton(R.drawable.ic_player_back, host.ui("返回")).apply {
                setOnClickListener { leavePlayer() }
            }
            controls.addView(pipButton, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(12)
                marginEnd = dp(12)
            })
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
            audioSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(v: SeekBar) { audioDragging = true }
                override fun onProgressChanged(v: SeekBar, progress: Int, user: Boolean) {
                    if (user) engine?.let { audioElapsed.text = clock(it.duration.coerceAtLeast(0) * progress / v.max) }
                }
                override fun onStopTrackingTouch(v: SeekBar) {
                    audioDragging = false
                    engine?.let { if (it.duration > 0) it.seekTo(it.duration * v.progress / v.max) }
                    showControls()
                }
            })
            controls.addView(back, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(12)
                marginStart = dp(12)
            })
            controls.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            controls.addView(audioPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                topMargin = dp(52)
                marginStart = dp(8)
                marginEnd = dp(8)
            })
            controls.addView(audioToggle, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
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

            fun applyFrame(offset: Float, previewX: Float? = null) {
                surface.translationX = offset
                picture.translationX = offset
                if (previewX != null) {
                    previewLayer.visibility = View.VISIBLE
                    previewLayer.translationX = previewX
                }
            }

            fun finishSettle(open: Boolean) {
                if (open) {
                    val target = swipeTarget
                    val placeholder = (peek.drawable as? BitmapDrawable)?.bitmap
                    pendingPlaceholder = placeholder
                    val showChrome = swipeControlsShown
                    swipeTarget = null
                    surface.translationX = 0f
                    picture.translationX = 0f
                    previewLayer.animate().cancel()
                    previewLayer.visibility = View.GONE
                    previewLayer.translationX = 0f
                    peek.bind(0, 640)
                    controls.animate().cancel()
                    controls.alpha = 1f
                    if (target != null) {
                        val attachment = client.state.value.viewableMedia(target.account, target.chat, target.message)
                        if (attachment?.fileId == target.fileId) {
                            if (attachment.kind == MediaKind.PHOTO) showPhoto(target) else showVideo(target)
                        }
                    }
                    if (!showChrome) {
                        controls.removeCallbacks(hide)
                        controls.animate().cancel()
                        controls.visibility = View.GONE
                        controls.alpha = 1f
                    }
                } else {
                    swipeTarget = null
                    surface.translationX = 0f
                    picture.translationX = 0f
                    previewLayer.animate().cancel()
                    previewLayer.visibility = View.GONE
                    previewLayer.translationX = 0f
                    peek.bind(0, 640)
                    controls.animate().cancel()
                    controls.alpha = 1f
                    if (swipeControlsShown) showControls() else {
                        controls.removeCallbacks(hide)
                        controls.visibility = View.GONE
                    }
                }
                swipeDirection = 0
                lastOffset = 0f
                swipeControlsShown = true
            }

            fun settleSwipe(open: Boolean, vx: Float) {
                swiping = false
                val width = swipeWidth.toFloat()
                val start = lastOffset
                val end = if (open) swipeDirection * width else 0f
                val previewStart = previewLayer.translationX
                val previewEnd = if (swipeDirection < 0) width else -width
                val shouldOpen = open && swipeTarget != null && lastOffset * swipeDirection > 0f
                controls.animate().cancel()
                if (!host.motionEnabled()) {
                    applyFrame(if (shouldOpen) end else 0f, if (shouldOpen) 0f else previewEnd)
                    finishSettle(shouldOpen)
                    return
                }
                val speed = abs(vx).coerceAtMost(dp(2400).toFloat())
                val duration = (if (shouldOpen) 240L - (speed / dp(2400).toFloat() * 110L).toLong()
                    else 220L - (speed / dp(2400).toFloat() * 70L).toLong()).coerceAtLeast(110L)
                val finalOffset = if (shouldOpen) swipeDirection * width else 0f
                val finalPreview = if (shouldOpen) 0f else previewEnd
                val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                    this.duration = duration
                    interpolator = if (shouldOpen) PathInterpolator(0.22f, 0f, 0f, 1f)
                    else PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
                    addUpdateListener { a ->
                        val t = (a.animatedValue as Float).coerceIn(0f, 1f)
                        applyFrame(start + (finalOffset - start) * t, previewStart + (finalPreview - previewStart) * t)
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (swipeAnimator !== animation) return
                            swipeAnimator = null
                            finishSettle(shouldOpen)
                        }
                        override fun onAnimationCancel(animation: Animator) {
                            if (swipeAnimator === animation) swipeAnimator = null
                        }
                    })
                }
                swipeAnimator = anim
                anim.start()
            }

            fun gesture(v: View, e: MotionEvent): Boolean {
                if (swipeAnimator?.isRunning == true) return true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        gestureCancelled = false
                        swiping = false
                        swipeTarget = null
                        swipeDirection = 0
                        lastOffset = 0f
                        downX = e.x
                        downY = e.y
                        swipeWidth = (root.width - root.paddingLeft - root.paddingRight).coerceAtLeast(1)
                        swipeControlsShown = controls.visibility == View.VISIBLE && controls.alpha > 0.5f
                        velocity?.recycle()
                        velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        velocity?.recycle()
                        velocity = null
                        if (swiping) {
                            gestureCancelled = true
                            settleSwipe(false, 0f)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (gestureCancelled) return true
                        velocity?.addMovement(e)
                        val dx = e.x - downX
                        val dy = e.y - downY
                        if (!swiping) {
                            val canSwipe = photoKey != null || video
                            if (canSwipe && abs(dx) > swipeSlop && abs(dx) > abs(dy) * 1.25f) {
                                swiping = true
                                swipeDirection = if (dx < 0f) -1 else 1
                                val id = photoKey ?: playback.key
                                val target = if (id != null) client.state.value.adjacentVisual(id, swipeDirection < 0) else null
                                val attachment = target?.attachment
                                if (id != null && target != null && attachment != null &&
                                    (attachment.kind == MediaKind.PHOTO || attachment.kind == MediaKind.VIDEO)) {
                                    swipeTarget = id.copy(message = target.id, fileId = attachment.fileId)
                                    preparePreview(attachment)
                                } else {
                                    swipeTarget = null
                                    previewLayer.visibility = View.GONE
                                }
                                controls.removeCallbacks(hide)
                                if (swipeControlsShown && host.motionEnabled()) {
                                    controls.animate().cancel()
                                    controls.animate().alpha(0.12f).setDuration(120).start()
                                }
                            }
                        }
                        if (swiping) {
                            val raw = dx - swipeDirection * swipeSlop
                            val width = swipeWidth.toFloat()
                            val offset = if (swipeTarget != null) raw.coerceIn(-width, width) else raw * 0.22f
                            lastOffset = offset
                            val target = swipeTarget
                            if (target != null) {
                                val previewX = if (swipeDirection < 0) width + offset else -width + offset
                                applyFrame(offset, previewX)
                            } else {
                                applyFrame(offset)
                            }
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (gestureCancelled) {
                            gestureCancelled = false
                            velocity?.recycle()
                            velocity = null
                            return true
                        }
                        velocity?.addMovement(e)
                        if (swiping) {
                            val tracker = velocity
                            tracker?.computeCurrentVelocity(1000)
                            val vx = tracker?.xVelocity ?: 0f
                            velocity?.recycle()
                            velocity = null
                            val width = swipeWidth.toFloat()
                            val farEnough = abs(lastOffset) > width * 0.28f || (abs(vx) > dp(520) &&
                                vx * swipeDirection > 0f)
                            settleSwipe(farEnough, vx)
                        } else {
                            val dx = e.x - downX
                            val dy = e.y - downY
                            if (abs(dx) < dp(10) && abs(dy) < dp(10)) v.performClick()
                            velocity?.recycle()
                            velocity = null
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        velocity?.recycle()
                        velocity = null
                        gestureCancelled = false
                        if (swiping) settleSwipe(false, 0f)
                    }
                }
                return true
            }

            surface.setOnClickListener {
                if (video && controls.visibility == View.VISIBLE && controls.alpha > 0.5f) toggleControls()
                else showControls()
            }
            picture.setOnTouchListener { v, e -> gesture(v, e) }
            poster.setOnClickListener { toggleControls() }
            poster.setOnTouchListener { v, e -> gesture(v, e) }
            surface.setOnTouchListener { v, e -> gesture(v, e) }
            root = FrameLayout(host).apply {
                setBackgroundColor(Color.BLACK)
                addView(previewLayer, MATCH_PARENT, MATCH_PARENT)
                addView(surface, MATCH_PARENT, MATCH_PARENT)
                addView(poster, MATCH_PARENT, MATCH_PARENT)
                addView(picture, MATCH_PARENT, MATCH_PARENT)
                addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
                addView(controls, MATCH_PARENT, MATCH_PARENT)
                addView(adBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                    topMargin = dp(12); leftMargin = dp(12); rightMargin = dp(12)
                })
                if (Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                    val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                    insets
                }
            }
            setContentView(root)
        }
        fun mode(small: Boolean) {
            if (small) {
                clearAds()
                controls.animate().cancel()
                controls.visibility = View.GONE
                controls.alpha = 1f
            } else showControls()
        }
        fun bind() {
            val placeholder = pendingPlaceholder
            pendingPlaceholder = null
            clearSwipe()
            controls.animate().cancel()
            controls.alpha = 1f
            poster.animate().cancel()
            posterFading = false
            poster.visibility = View.GONE
            poster.setImageDrawable(null)
            poster.alpha = 1f
            val photo = photoKey
            if (photo != null) {
                val attachment = client.state.value.viewableMedia(photo.account, photo.chat, photo.message)
                if (attachment?.fileId != photo.fileId) return closeView()
                video = false
                clearAds()
                detach()
                surface.visibility = View.GONE
                picture.visibility = View.VISIBLE
                controls.removeCallbacks(tick)
                controls.removeCallbacks(hide)
                pipButton.visibility = View.GONE
                bar.visibility = View.GONE
                audioPanel.visibility = View.GONE
                audioToggle.visibility = View.GONE
                status.visibility = View.GONE
                picture.bind(photo.fileId, 2048, placeholder) {
                    Toast.makeText(host, host.ui("图片加载失败，请重试"), Toast.LENGTH_SHORT).show()
                }
                updatePip()
                showControls()
                return
            }
            val item = playback.item ?: return finish()
            if (item.kind != MediaKind.VIDEO) { clearAds() }
            if (picture.visibility == View.VISIBLE) {
                picture.visibility = View.GONE
                picture.bind(0, 2048)
            }
            video = item.kind == MediaKind.VIDEO
            pipButton.visibility = if (video && supportsPip) View.VISIBLE else View.GONE
            status.visibility = View.GONE
            status.translationY = 0f
            if (video) {
                surface.visibility = View.VISIBLE
                bar.visibility = View.VISIBLE
                audioPanel.visibility = View.GONE
                audioToggle.visibility = View.GONE
                rewind.visibility = View.VISIBLE
                forward.visibility = View.VISIBLE
                toggle.visibility = View.VISIBLE
                seek.visibility = View.VISIBLE
                seek.progress = 0
                seek.secondaryProgress = 0
                if (placeholder != null) {
                    poster.setImageBitmap(placeholder)
                    poster.visibility = View.VISIBLE
                }
                val adTarget = playback.key
                if (adTarget != null && adTarget != adKey) loadVideoAds(adTarget)
            } else {
                surface.visibility = View.GONE
                bar.visibility = View.GONE
                audioPanel.visibility = View.VISIBLE
                audioToggle.visibility = View.VISIBLE
                audioTitle.text = item.name.ifBlank { host.ui("音频") }
                audioSeek.progress = 0
                audioSeek.secondaryProgress = 0
                audioElapsed.text = clock(0)
                audioTotal.text = clock(0)
            }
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
            val icon = if (playing) R.drawable.ic_player_pause else R.drawable.ic_player_play
            val description = host.ui(if (playing) "暂停" else "播放")
            toggle.setImageResource(icon)
            toggle.contentDescription = description
            audioToggle.setImageResource(icon)
            audioToggle.contentDescription = description
            if (video && poster.visibility == View.VISIBLE && p.playbackState == Player.STATE_READY) dismissPoster()
        }
        override fun onEvents(player: Player, events: Player.Events) {
            if (player.playbackState == Player.STATE_ENDED) clearAds()
            if (playback.failed || player.playerError != null) dismissPosterImmediate()
            updateButton()
            if (events.contains(Player.EVENT_VIDEO_SIZE_CHANGED) || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) updatePip()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || player.playbackState == Player.STATE_ENDED) showControls()
        }
        fun detach() {
            controls.removeCallbacks(tick)
            controls.removeCallbacks(hide)
            clearAds()
            controls.animate().cancel()
            clearSwipe()
            poster.animate().cancel()
            posterFading = false
            if (bound) {
                engine?.removeListener(this)
                bound = false
            }
            surface.player = null
        }
    }
}
