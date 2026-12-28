package org.nerogram.client

import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun AudioButton(playing: Boolean, click: () -> Unit) {
    FilledIconButton(click, Modifier.size(46.dp)) {
        Icon(painterResource(if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play),
            LocalContext.current.ui(if (playing) "暂停" else "播放"), Modifier.size(32.dp))
    }
}

@Composable
private fun Track(a: Attachment, modifier: Modifier, selected: Boolean = false) {
    val ctx = LocalContext.current
    val title = a.name.substringAfter(" — ").ifBlank { ctx.ui(if (a.kind == MediaKind.VOICE) "语音" else "音频") }
    val subtitle = listOf(a.name.substringBefore(" — ", ""), if (a.duration > 0) playbackClock(a.duration * 1000L) else "")
        .filter { it.isNotBlank() }.joinToString(" · ")
    Column(modifier) {
        Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackMenu(client: Client, id: PlaybackKey, dismiss: () -> Unit, close: () -> Unit) {
    val ctx = LocalContext.current
    DropdownMenu(expanded = true, onDismissRequest = dismiss) {
        DropdownMenuItem(text = { Text(ctx.ui("跳转到消息")) }, onClick = {
            dismiss()
            if (client.state.value.activePlayback == id) {
                close()
                client.jumpToPlayback(id)
            }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MiniAudio(client: Client, playback: MediaPlayback, account: Int, onJump: () -> Unit = {}) {
    val id = playback.key ?: return
    val a = playback.item ?: return
    if (id.account != account || a.kind == MediaKind.VIDEO) return
    val ctx = LocalContext.current
    var menu by remember(id) { mutableStateOf(false) }
    var expanded by remember(account) { mutableStateOf(false) }
    if (expanded) ModalBottomSheet(onDismissRequest = { expanded = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.78f)) {
            AudioPanel(client, playback, { expanded = false }, onJump)
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        if (menu) PlaybackMenu(client, id, { menu = false }, onJump)
        Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { menu = true }, onClick = {
            if (id.valid(client.state.value)) expanded = true
        }).padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(playback::toggle) {
                Icon(painterResource(if (playback.playing) R.drawable.ic_media_pause else R.drawable.ic_media_play),
                    ctx.ui(if (playback.playing) "暂停" else "播放"), Modifier.size(32.dp), MaterialTheme.colorScheme.primary)
            }
            Track(a, Modifier.weight(1f))
            TextButton(playback::cycleSpeed) { Text("${playback.speed}×") }
            IconButton(playback::close) { Icon(painterResource(R.drawable.ic_audio_close), ctx.ui("关闭")) }
        }
    }
}

@Composable
internal fun AudioPanel(client: Client, playback: MediaPlayback, back: () -> Unit, onJump: () -> Unit = {}) {
    val id = playback.key ?: return
    val player = playback.engine ?: return
    val a = playback.item ?: return
    val state by client.state.collectAsStateWithLifecycle()
    val queue = remember(state.messages, state.shared, state.playbackQueue, state.selected?.id, state.account, state.auth, id) { state.audioQueue(id) }
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val index = queue.indexOfFirst { it.id == id.message }
    var menu by remember(id) { mutableStateOf(false) }
    val wrap = playback.loop == Player.REPEAT_MODE_ALL
    LaunchedEffect(index) { if (index >= 0) list.scrollToItem(index) }
    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { Icon(painterResource(R.drawable.ic_arrow_down), ctx.ui("收起")) }
                Text(ctx.ui(if (a.kind == MediaKind.AUDIO) "音频" else "语音"), Modifier.weight(1f))
                TextButton(playback::cycleSpeed) { Text("${playback.speed}×") }
                IconButton(playback::close) { Icon(painterResource(R.drawable.ic_audio_close), ctx.ui("关闭")) }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val height = maxHeight
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
                        LazyColumn(Modifier.fillMaxWidth().height(height * .48f), state = list) {
                            items(queue, key = { it.id }) { m ->
                                val media = m.attachment ?: return@items
                                val selected = id.message == m.id
                                val play = { if (selected) playback.toggle() else playback.start(id.copy(message = m.id, fileId = media.fileId)) }
                                val click = if (selected) Modifier.combinedClickable(onLongClick = { menu = true }, onClick = play)
                                    else Modifier.clickable(onClick = play)
                                Row(Modifier.fillMaxWidth().then(click).padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    AudioButton(selected && playback.playing, play)
                                    Track(media, Modifier.weight(1f).padding(horizontal = 10.dp), selected)
                                    if (media.path.isBlank()) IconButton({ client.download(media.fileId) }, enabled = !media.downloading) {
                                        Icon(painterResource(R.drawable.ic_download), ctx.ui("下载"))
                                    }
                                }
                            }
                        }
                    }
                    Box {
                        Track(a, Modifier.fillMaxWidth().combinedClickable(onLongClick = { menu = true },
                            onClick = playback::toggle).padding(start = 12.dp, top = 20.dp))
                        if (menu) PlaybackMenu(client, id, { menu = false }) { back(); onJump() }
                    }
                    if (playback.failed || player.playerError != null) Text(ctx.ui("播放失败，文件可能已损坏或不支持此格式"), color = colors.error)
                    key(id) { Timeline(player, true) {} }
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically) {
                        if (a.kind == MediaKind.AUDIO) IconButton({ playback.loop = (playback.loop + 1) % 3 }) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_audio_repeat), ctx.ui(when (playback.loop) {
                                    Player.REPEAT_MODE_ONE -> "单曲循环"
                                    Player.REPEAT_MODE_ALL -> "列表循环"
                                    else -> "顺序播放"
                                }), tint = if (playback.loop == 0) colors.onSurfaceVariant else colors.primary)
                                if (playback.loop == Player.REPEAT_MODE_ONE) Text("1", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        IconButton({ playback.step(-1) }, enabled = index > 0 || wrap && index >= 0) {
                            Icon(painterResource(R.drawable.ic_audio_previous), ctx.ui("上一曲"), Modifier.size(32.dp))
                        }
                        IconButton(playback::toggle, Modifier.size(64.dp)) {
                            Icon(painterResource(if (playback.playing) R.drawable.ic_media_pause else R.drawable.ic_media_play),
                                ctx.ui(if (playback.playing) "暂停" else "播放"), Modifier.size(60.dp))
                        }
                        IconButton({ playback.step(1) }, enabled = index >= 0 && (index < queue.lastIndex || wrap)) {
                            Icon(painterResource(R.drawable.ic_audio_next), ctx.ui("下一曲"), Modifier.size(32.dp))
                        }
                        if (a.kind == MediaKind.AUDIO) TextButton(playback::cycleSpeed) { Text("${playback.speed}×") }
                    }
                    if (a.kind == MediaKind.AUDIO && index >= 0) key(id) {
                        var busy by remember { mutableStateOf(false) }
                        var added by remember { mutableStateOf(false) }
                        Button({
                            busy = true
                            scope.launch {
                                val reply = CompletableDeferred<Boolean>()
                                client.profileAudio(id) { reply.complete(it) }
                                added = withTimeoutOrNull(15000) { reply.await() } == true
                                busy = false
                                if (!added) Toast.makeText(ctx, ctx.ui("请重试"), Toast.LENGTH_SHORT).show()
                            }
                        }, Modifier.fillMaxWidth().padding(bottom = 12.dp), enabled = !busy && !added) {
                            Text(ctx.ui(if (added) "已添加到个人资料页" else "添加到个人资料页"))
                        }
                    }
                }
            }
        }
    }
}
