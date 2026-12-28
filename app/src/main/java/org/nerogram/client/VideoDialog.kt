package org.nerogram.client

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import org.nerogram.client.ui.theme.NeroTheme

internal fun playMedia(activity: Activity, client: Client, chatId: Long, message: Message) {
    val key = PlaybackKey(client.state.value.account, chatId, message.id, message.attachment?.fileId ?: return)
    if (!key.valid(client.state.value)) return
    val playback = (activity.application as NeroApp).transfers.player
    try {
        if (message.attachment.kind != MediaKind.VIDEO) {
            if (playback.key == key) playback.toggle() else playback.start(key)
            return
        }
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

class PlaybackActivity : ComponentActivity() {
    companion object {
        internal const val EXTRA_PHOTO = "photo"
        internal const val EXTRA_ACCOUNT = "account"
        internal const val EXTRA_CHAT = "chat"
        internal const val EXTRA_MESSAGE = "message"
        internal const val EXTRA_FILE = "file"
    }
    private val playback get() = (application as NeroApp).transfers.player
    private val client get() = (application as NeroApp).client
    private val pictures by lazy { Pictures(client) }
    private var current by mutableStateOf<PlaybackKey?>(null)
    private var photo by mutableStateOf(false)
    private val video get() = !photo && playback.item?.kind == MediaKind.VIDEO
    private var started by mutableStateOf(false)
    private var small by mutableStateOf(false)
    private var chrome by mutableStateOf(true)
    private var revision by mutableIntStateOf(0)
    private var leftPip = false
    private val closeView: () -> Unit = {
        playback.closed = null
        current = null
        finish()
    }
    private val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private fun params(): PictureInPictureParams {
        val size = playback.engine?.videoSize
        val ratio = if (size != null && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16f / 9
        return PictureInPictureParams.Builder().apply {
            setAspectRatio(Rational((ratio.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000))
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(video && playback.active)
        }.build()
    }
    private fun updatePip() {
        if (supportsPip && !isFinishing) runCatching { setPictureInPictureParams(params()) }
    }
    private fun pip() {
        if (supportsPip && !isInPictureInPictureMode && !isFinishing && video)
            runCatching { enterPictureInPictureMode(params()) }
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && playback.active) pip()
    }
    override fun onPictureInPictureModeChanged(active: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(active, config)
        small = active
        leftPip = !active
        if (!active && !isFinishing) {
            chrome = true
            if (!started) {
                if (playback.closed === closeView) playback.close()
                finish()
            }
        }
    }
    override fun onResume() {
        super.onResume()
        applyMotionRate()
        leftPip = false
    }
    private fun showPhoto(target: PlaybackKey) {
        if (playback.closed === closeView) {
            playback.closed = null
            playback.close()
        }
        photo = true
        current = target
        intent.putExtra(EXTRA_PHOTO, true).putExtra(EXTRA_ACCOUNT, target.account)
            .putExtra(EXTRA_CHAT, target.chat).putExtra(EXTRA_MESSAGE, target.message).putExtra(EXTRA_FILE, target.fileId)
        updatePip()
    }
    private fun bindPlayer() {
        val target = playback.key ?: return finish()
        if (playback.item == null) return finish()
        photo = false
        intent.removeExtra(EXTRA_PHOTO)
        current = target
        playback.closed = closeView
        updatePip()
    }
    private fun openAdjacent(target: PlaybackKey) {
        val item = client.state.value.viewableMedia(target.account, target.chat, target.message)
        if (item?.fileId != target.fileId) return
        if (item.kind == MediaKind.PHOTO) showPhoto(target)
        else if (item.kind == MediaKind.VIDEO) {
            playback.start(target)
            bindPlayer()
        }
    }
    private fun readIntent(from: Intent) {
        chrome = true
        revision++
        if (!from.getBooleanExtra(EXTRA_PHOTO, false)) return bindPlayer()
        val target = PlaybackKey(from.getIntExtra(EXTRA_ACCOUNT, -1), from.getLongExtra(EXTRA_CHAT, 0L),
            from.getLongExtra(EXTRA_MESSAGE, 0L), from.getIntExtra(EXTRA_FILE, 0))
        if (target.validVisual(client.state.value)) showPhoto(target) else finish()
    }
    private fun leavePlayer() {
        if (playback.closed === closeView) {
            if (video) {
                playback.close()
                return
            }
            playback.closed = null
        }
        finish()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        small = isInPictureInPictureMode
        readIntent(intent)
        setContent {
            NeroTheme {
                val lock = (application as NeroApp).appLock
                if (lock.locked) {
                    LockPrompt(lock)
                    return@NeroTheme
                }
                BackHandler { leavePlayer() }
                LaunchedEffect(current?.chat, photo || video) {
                    val target = current ?: return@LaunchedEffect
                    if (!target.validVisual(client.state.value)) return@LaunchedEffect
                    val conversation = client.state.value.conversationId
                    for (index in SharedTab.MEDIA.indices)
                        client.loadShared(target.account, conversation, target.chat, index) {}
                }
                val target = current
                if (started && target != null) key(revision) {
                    if (!photo && !video) AudioPanel(client, playback, ::leavePlayer)
                    else PlaybackScreen(client, pictures, target, photo, video, if (photo) null else playback.engine,
                        playback.item?.name.orEmpty(), { !photo && playback.failed }, small, supportsPip,
                        chrome, { chrome = it }, ::leavePlayer, ::pip, ::updatePip, ::openAdjacent)
                }
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }
    override fun onStart() {
        super.onStart()
        if (photo) {
            if (current?.validVisual(client.state.value) != true) return finish()
        } else bindPlayer()
        if (isFinishing) return
        started = true
        chrome = true
        (application as NeroApp).foreground()
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }
    override fun onStop() {
        started = false
        revision++
        if (leftPip && !isFinishing && playback.closed === closeView) {
            playback.close()
            finish()
        }
        (application as NeroApp).notices.stop()
        super.onStop()
    }
    override fun onDestroy() {
        pictures.clear()
        if (playback.closed === closeView) {
            playback.closed = null
            if (isFinishing) playback.close()
        }
        super.onDestroy()
    }
}
