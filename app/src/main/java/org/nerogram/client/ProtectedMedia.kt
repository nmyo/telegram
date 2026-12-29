package org.nerogram.client

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

// A one-shot item can disappear from the timeline as soon as TDLib receives openMessageContent.
// Keep only the active decoder, never a gallery entry, cache entry or playback bookmark.
@Composable
internal fun ProtectedMedia(client: Client, pictures: Pictures, chat: Long, message: Message, close: () -> Unit) {
    val item = message.attachment ?: return
    val account = remember { client.state.value.account }
    val context = LocalContext.current
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var failed by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(!message.selfDestruct) }
    var opened by remember { mutableStateOf(false) }
    val video = item.kind == MediaKind.VIDEO
    val photo = item.kind == MediaKind.PHOTO
    fun opened() {
        if (!opened && held && client.state.value.account == account) {
            opened = true
            client.openContent(chat, message.id)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { close() }
    LaunchedEffect(Unit) {
        client.state.first { state -> state.account != account || state.selected?.id != chat || state.auth != Auth.READY ||
            (!(opened && message.selfDestructImmediately) && state.messages.none {
                it.id == message.id && it.attachment?.fileId == item.fileId && it.selfDestruct == message.selfDestruct
            }) }
        close()
    }
    LaunchedEffect(opened) {
        if (opened && message.selfDestructTime > 0) { delay(message.selfDestructTime * 1000L); close() }
    }
    DisposableEffect(Unit) { onDispose { player?.release() } }
    LaunchedEffect(Unit) {
        try {
            val path = client.resolve(account, item.fileId, 24) ?: error("Unavailable")
            if (photo) bitmap = withContext(Dispatchers.IO) { pictures.decodeSample(path, 2048) } ?: error("Decode")
            else {
                require(video || item.kind == MediaKind.VOICE || item.kind == MediaKind.AUDIO)
                val engine = ExoPlayer.Builder(context).build()
                player = engine
                engine.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { if (video) opened() }
                    override fun onIsPlayingChanged(isPlaying: Boolean) { if (!video && isPlaying) opened() }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) close() }
                    override fun onPlayerError(error: PlaybackException) { failed = true }
                })
                engine.setMediaItem(MediaItem.fromUri(Uri.fromFile(java.io.File(path))))
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            val engine = player
            val image = bitmap
            when {
                failed -> Text(context.ui("加载失败"), color = Color.White)
                image == null && engine == null -> CircularProgressIndicator()
                else -> Box(Modifier.fillMaxSize().pointerInput(message.selfDestruct) {
                    if (!message.selfDestruct) return@pointerInput
                    detectTapGestures(onPress = {
                        held = true
                        try { tryAwaitRelease() } finally { held = false; close() }
                    })
                }, contentAlignment = Alignment.Center) {
                    if (!held) Text(context.ui("按住查看，松开关闭"), color = Color.White)
                    else if (image != null) {
                        Image(image.asImageBitmap(), null, Modifier.fillMaxSize())
                        LaunchedEffect(image) { withFrameNanos { }; opened() }
                    } else if (engine != null) {
                        if (video) AndroidExternalSurface(Modifier.aspectRatio(item.width.coerceAtLeast(1).toFloat() /
                            item.height.coerceAtLeast(1)), isSecure = true) {
                            onSurface { surface, _, _ ->
                                engine.setVideoSurface(surface)
                                engine.prepare(); engine.play()
                            }
                        } else {
                            Text(context.ui("语音"), color = Color.White)
                            LaunchedEffect(engine) { engine.prepare(); engine.play() }
                        }
                    }
                }
            }
            TextButton(close, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Text(context.ui("关闭")) }
        }
    }
}
