@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.nerogram.client

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

private data class AdOptions(val title: String, val choices: List<Pair<String, String>>)

@Composable
private fun VideoAds(client: Client, pictures: Pictures, id: PlaybackKey, playing: Boolean, modifier: Modifier, hidden: Boolean) {
    val active by rememberUpdatedState(playing && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused)
    var visible by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    if (url.isNotBlank()) SponsorLink(client, url) { url = "" }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf<VideoAdvertisement?>(null) }
    var unlocked by remember { mutableStateOf(false) }
    var dismiss by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var options by remember { mutableStateOf<AdOptions?>(null) }
    var reporting by remember { mutableStateOf<VideoAdvertisement?>(null) }
    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun report(ad: VideoAdvertisement, option: String) {
        client.reportAd(2, id.chat, id.message, ad.uniqueId, option) { result ->
            scope.launch {
                when (result.type) {
                    "reportSponsoredResultOk" -> message(context.ui("已提交举报"))
                    "reportSponsoredResultOptionRequired" -> {
                        val array = result.optJSONArray("options") ?: return@launch
                        val choices = buildList {
                            for (i in 0 until array.length()) {
                                val entry = array.optJSONObject(i) ?: continue
                                add(entry.optString("text") to entry.optString("id"))
                            }
                        }
                        if (choices.isNotEmpty()) {
                            reporting = ad
                            options = AdOptions(result.optString("title").ifBlank { context.ui("举报广告") }, choices)
                        }
                    }
                    "reportSponsoredResultFailed" -> message(context.ui("广告已过期或不存在"))
                    else -> message(result.errorMessage() ?: context.ui("举报失败"))
                }
            }
        }
    }
    LaunchedEffect(id) {
        val response = CompletableDeferred<VideoAdvertisements>()
        client.videoAds(id.chat, id.message) { response.complete(it) }
        val ads = response.await()
        ads.items.forEachIndexed { index, ad ->
            suspend fun waitActive(ms: Long, displayed: Boolean, closed: CompletableDeferred<Unit>? = null) {
                var remaining = ms
                var last = android.os.SystemClock.elapsedRealtime()
                while (closed?.isCompleted != true) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (active && (!displayed || visible)) {
                        remaining -= (now - last).coerceAtMost(100)
                        if (remaining <= 0) return
                    }
                    last = now
                    delay(50)
                }
            }
            waitActive((if (index == 0) ads.startDelay else ads.betweenDelay).coerceAtLeast(0) * 1000L, false)
            val minimum = ad.minDuration.coerceAtLeast(0) * 1000L
            val maximum = (ad.maxDuration.takeIf { it > 0 } ?: 30) * 1000L
            val close = CompletableDeferred<Unit>()
            dismiss = close
            current = ad
            unlocked = false
            visible = false
            waitActive(0, true)
            client.viewVideoAd(ad.uniqueId)
            waitActive(minOf(minimum, maximum), true)
            unlocked = true
            waitActive(maximum - minimum, true, close)
            current = null
            dismiss = null
        }
    }
    if (hidden) return
    current?.let { ad -> key(ad.uniqueId) {
        val source = pressSource()
        Surface(interactionSource = source, onClick = {
            client.clickVideoAd(ad.uniqueId, ad.sponsorUrl)
            url = ad.sponsorUrl
        }, modifier = modifier.fillMaxWidth().pressMotion(source).adVisibility { visible = it }, shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface.copy(alpha = .94f)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SponsorImage(pictures, ad.avatar, Modifier.size(32.dp).clip(CircleShape))
                    Text(ad.title.ifBlank { context.ui("赞助") }, Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    if (ad.canBeReported) TextButton(onClick = { report(ad, "") }) { Text(context.ui("举报")) }
                    TextButton(enabled = unlocked, onClick = { dismiss?.complete(Unit) }) { Text(context.ui("关闭")) }
                }
                Text(listOf(context.ui("赞助"), ad.sponsorName).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(listOf(ad.text, ad.additionalInfo).filter { it.isNotBlank() }.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    } }
    options?.let { menu ->
        BackHandler { options = null }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).clickable { options = null },
            contentAlignment = Alignment.Center) {
            Surface(Modifier.padding(20.dp).widthIn(max = 460.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
                    Text(menu.title, style = MaterialTheme.typography.titleLarge)
                    menu.choices.forEach { (label, value) ->
                        Text(label, Modifier.fillMaxWidth().clickable {
                            options = null
                            reporting?.let { report(it, value) }
                        }.padding(vertical = 14.dp))
                    }
                    TextButton(onClick = { options = null }, modifier = Modifier.align(Alignment.End)) { Text(context.ui("取消")) }
                }
            }
        }
    }
}

private class GalleryGesture {
    var x by mutableFloatStateOf(0f)
    var pan by mutableStateOf(Offset.Zero)
    var zoom by mutableFloatStateOf(1f)
    var direction by mutableIntStateOf(0)
    var next by mutableStateOf<PlaybackKey?>(null)
    var preview by mutableStateOf<Bitmap?>(null)
    var previewFile by mutableIntStateOf(0)
    var previewVideo by mutableStateOf(false)
    var settling = false
    fun reset() {
        x = 0f
        direction = 0
        next = null
        preview = null
        previewFile = 0
        settling = false
    }
}

private fun Modifier.galleryInput(
    g: GalleryGesture, client: Client, id: PlaybackKey, photo: Boolean, motion: Boolean, edgeTap: Boolean,
    tap: () -> Unit, open: (PlaybackKey) -> Unit
) = pointerInput(g) {
    coroutineScope {
        val animationScope = this
        awaitEachGesture {
            val down = awaitFirstDown()
            if (g.settling) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val width = size.width.coerceAtLeast(1).toFloat()
            val slop = viewConfiguration.touchSlop
            var multi = false
            var moved = false
            var cancelled = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) { cancelled = true; break }
                val point = event.changes.first()
                tracker.addPosition(point.uptimeMillis, point.position)
                val delta = point.position - down.position
                if (delta.getDistance() > slop) moved = true
                if (event.changes.none { it.pressed }) break
                if (event.changes.size > 1) {
                    multi = true
                    if (g.direction != 0) g.reset()
                }
                if (multi || g.zoom > 1f) {
                    if (photo) {
                        val scale = (g.zoom * event.calculateZoom()).coerceIn(1f, 6f)
                        val center = event.calculateCentroid(useCurrent = false)
                        if (!center.isSpecified) continue
                        val focus = center - Offset(width / 2, size.height / 2f)
                        val shift = (g.pan - focus) * (scale / g.zoom) + focus + event.calculatePan()
                        val dx = width * (scale - 1) / 2
                        val dy = size.height * (scale - 1) / 2
                        g.pan = Offset(shift.x.coerceIn(-dx, dx), shift.y.coerceIn(-dy, dy))
                        g.zoom = scale
                    }
                } else {
                    if (g.direction == 0 && abs(delta.x) > slop && abs(delta.x) > abs(delta.y) * 1.25f) {
                        g.direction = if (delta.x < 0) -1 else 1
                        val next = client.state.value.adjacentVisual(id, g.direction < 0)
                        val item = next?.attachment
                        if (next != null && item != null && (item.kind == MediaKind.PHOTO || item.kind == MediaKind.VIDEO)) {
                            g.next = id.copy(message = next.id, fileId = item.fileId)
                            g.previewVideo = item.kind == MediaKind.VIDEO
                            g.previewFile = item.previewId.takeIf { it > 0 } ?: if (g.previewVideo) 0 else item.fileId
                        }
                    }
                    if (g.direction != 0) {
                        val raw = delta.x - g.direction * slop
                        g.x = if (g.next == null) raw * .22f else raw.coerceIn(-width, width)
                    }
                }
                event.changes.forEach { it.consume() }
            }
            if (g.direction == 0) {
                if (!multi && !moved && !cancelled) {
                    val x = down.position.x / width
                    val next = if (edgeTap && g.zoom == 1f && (x < .2f || x > .8f))
                        client.state.value.adjacentVisual(id, x > .8f) else null
                    val media = next?.attachment
                    if (media != null) open(id.copy(message = next.id, fileId = media.fileId)) else tap()
                }
            } else {
                val velocity = tracker.calculateVelocity().x
                val target = g.next?.takeIf { !cancelled && g.x * g.direction > 0 &&
                    (abs(g.x) > width * .28f || velocity * g.direction > 520.dp.toPx()) }
                val speed = (abs(velocity) / 2400.dp.toPx()).coerceAtMost(1f)
                val duration = if (target != null) 300 - (80 * speed).toInt() else 260 - (60 * speed).toInt()
                g.settling = true
                animationScope.launch {
                    val end = if (target != null) width * g.direction else 0f
                    if (motion) animate(g.x, end, animationSpec = tween(duration)) { value, _ -> g.x = value }
                    if (target != null) open(target)
                    g.reset()
                }
            }
        }
    }
}

@Composable
private fun Photo(bitmap: Bitmap, modifier: Modifier = Modifier) {
    Image(remember(bitmap) { bitmap.asImageBitmap() }, LocalContext.current.ui("图片"), modifier.fillMaxSize())
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlaybackScreen(
    client: Client, pictures: Pictures, id: PlaybackKey, photo: Boolean, video: Boolean,
    player: Player?, title: String, failed: () -> Boolean, small: Boolean, supportsPip: Boolean,
    chrome: Boolean, setChrome: (Boolean) -> Unit, back: () -> Unit, pip: () -> Unit,
    updatePip: () -> Unit, open: (PlaybackKey) -> Unit
) {
    val context = LocalContext.current
    val motion = context.motionEnabled()
    var placeholder by remember { mutableStateOf<Pair<PlaybackKey, Bitmap>?>(null) }
    var adPlaying by remember(id, player) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
    key(id, player) {
        val g = remember(small) { GalleryGesture() }
        var bitmap by remember { mutableStateOf(placeholder?.takeIf { it.first == id }?.second) }
        var ready by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf(failed() || player?.playerError != null) }
        var playing by remember { mutableStateOf(player?.isPlaying == true) }
        var ended by remember { mutableStateOf(player?.playbackState == Player.STATE_ENDED) }
        var pauseIcon by remember { mutableStateOf(player?.playWhenReady == true && !ended) }
        var buffering by remember { mutableStateOf(false) }
        var ratio by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        var interaction by remember { mutableIntStateOf(0) }
        val show = { setChrome(true); interaction++; Unit }
        val toggleChrome by rememberUpdatedState({ if (chrome) setChrome(false) else show() })
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(Unit) {
            placeholder = null
            if (photo) {
                if (client.state.value.account != id.account) return@LaunchedEffect
                val full = pictures.load(id.fileId, 2048)
                if (client.state.value.account == id.account) {
                    if (full == null) error = true
                    else { bitmap = full; ready = true }
                }
            }
        }
        LaunchedEffect(ready) {
            if (ready && (photo || video)) {
                withFrameNanos { }
                if (client.state.value.account == id.account) client.openContent(id.chat, id.message)
            }
        }
        LaunchedEffect(g, g.next) {
            if (g.previewFile > 0 && client.state.value.account == id.account) g.preview = pictures.load(g.previewFile, 640)
        }
        if (player != null) {
            DisposableEffect(player, owner) {
                fun refresh() {
                    val size = player.videoSize
                    ratio = if (size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
                    ended = player.playbackState == Player.STATE_ENDED
                    playing = player.isPlaying
                    pauseIcon = player.playWhenReady && !ended
                    buffering = pauseIcon && player.playbackState == Player.STATE_BUFFERING
                    error = failed() || player.playerError != null
                }
                val listener = object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        refresh()
                        if (events.contains(Player.EVENT_RENDERED_FIRST_FRAME)) ready = true
                        if (events.contains(Player.EVENT_VIDEO_SIZE_CHANGED) || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) ||
                            events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) updatePip()
                        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) || ended) show()
                    }
                }
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) player.removeListener(listener)
                }
                owner.lifecycle.addObserver(observer)
                player.addListener(listener)
                refresh()
                onDispose {
                    owner.lifecycle.removeObserver(observer)
                    player.removeListener(listener)
                }
            }
            LaunchedEffect(player) {
                while (isActive && !error) {
                    delay(400)
                    error = failed() || player.playerError != null
                }
            }
        }
        val swiping = g.direction != 0
        LaunchedEffect(chrome, interaction, playing, swiping, dragging, small) {
            if (chrome && !swiping && !dragging && !small && (photo || playing && video)) {
                delay(3000)
                setChrome(false)
            }
        }
        val controlsAlpha by animateFloatAsState(when {
            small || !chrome -> 0f
            swiping && motion -> .12f
            else -> 1f
        }, tween(if (motion && !small) 220 else 0), label = "controls")
        val insets = if (small) Modifier else Modifier.windowInsetsPadding(
            WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))
        val visual = photo || video
        BoxWithConstraints(Modifier.fillMaxSize().background(if (visual) Color.Black else MaterialTheme.colorScheme.background)
            .then(insets).clipToBounds(), contentAlignment = Alignment.Center) {
            val screenWidth = constraints.maxWidth
            val frameGap = if (ratio > 0f) ((maxHeight - maxWidth / ratio) / 2).coerceAtLeast(0.dp) else 0.dp
            val frame = if (ratio > 0f && ratio.isFinite()) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize()
            val input = if (small || !visual) Modifier else Modifier.galleryInput(g, client, id, photo, motion,
                context.getSharedPreferences("appearance", 0).getBoolean("edgeTap", false),
                { toggleChrome() }) { target ->
                placeholder = g.preview?.let { target to it }
                open(target)
            }.semantics { onClick { toggleChrome(); true } }
            Box(Modifier.fillMaxSize().then(input), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().offset { IntOffset(g.x.roundToInt(), 0) }, contentAlignment = Alignment.Center) {
                    if (video && player != null) {
                        AndroidExternalSurface(modifier = frame, isSecure = true) {
                            onSurface { surface, _, _ ->
                                player.setVideoSurface(surface)
                                surface.onDestroyed { player.clearVideoSurface(surface) }
                            }
                        }
                    }
                    val posterAlpha by animateFloatAsState(if (error || video && ready || bitmap == null) 0f else 1f,
                        tween(if (motion && !error) 240 else 0), label = "poster")
                    LaunchedEffect(ready, posterAlpha) { if (video && ready && posterAlpha == 0f) bitmap = null }
                    bitmap?.let {
                        Photo(it, Modifier.graphicsLayer {
                            alpha = posterAlpha
                            scaleX = g.zoom; scaleY = g.zoom
                            translationX = g.pan.x; translationY = g.pan.y
                        })
                    }
                    if ((buffering || photo && !ready && bitmap == null) && !error) CircularProgressIndicator()
                }
                if (g.next != null) Box(Modifier.fillMaxSize().offset {
                    IntOffset(g.x.roundToInt() - g.direction * screenWidth, 0)
                }.background(Color.Black), contentAlignment = Alignment.Center) {
                    g.preview?.let { Photo(it) }
                    if (g.previewVideo) Icon(painterResource(R.drawable.ic_player_play), context.ui("播放"),
                        Modifier.size(44.dp), tint = Color.White)
                }
            }
            if (error) Text(context.ui(if (photo) "图片加载失败，请重试" else "播放失败，文件可能已损坏或不支持此格式"), Modifier.padding(16.dp),
                color = if (visual) Color.White else MaterialTheme.colorScheme.onBackground)
            if (!small && (chrome || controlsAlpha > 0f)) Box(Modifier.fillMaxSize().graphicsLayer { alpha = controlsAlpha }) {
                PlaybackIcon(R.drawable.ic_player_back, context.ui("返回"), Modifier.padding(8.dp), back)
                if (video && supportsPip) PlaybackIcon(R.drawable.ic_player_pip, context.ui("画中画"),
                    Modifier.align(Alignment.TopEnd).padding(8.dp), pip)
                if (player != null && !error) {
                    val toggle = {
                        when {
                            player.playbackState == Player.STATE_ENDED -> { player.seekTo(0); player.play() }
                            player.playWhenReady -> player.pause()
                            else -> player.play()
                        }
                        show()
                    }
                    val icon = if (pauseIcon) R.drawable.ic_player_pause else R.drawable.ic_player_play
                    val label = context.ui(if (pauseIcon) "暂停" else "播放")
                    if (video) {
                        Surface(Modifier.align(Alignment.BottomCenter).padding(bottom = frameGap),
                            color = Color.Transparent, contentColor = Color.White) {
                            Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = .55f)))).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Skip(player, -10000, show)
                                    PlaybackIcon(icon, label, Modifier, toggle)
                                    Skip(player, 10000, show)
                                }
                                Timeline(player, false) { dragging = it; show() }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 60.dp)) {
                            Text(title.ifBlank { context.ui("音频") }, color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Timeline(player, true) { dragging = it; show() }
                        }
                        PlaybackIcon(icon, label, Modifier.align(Alignment.Center).size(76.dp), toggle)
                    }
                }
            }
            SideEffect { adPlaying = playing && ready && !ended }
        }
    }
    if (video) key(id.account, id.chat) {
        val source = remember { id }
        VideoAds(client, pictures, source, adPlaying && !small, Modifier.align(Alignment.TopCenter).padding(12.dp), small)
    }
    }
}

@Composable
private fun PlaybackIcon(icon: Int, label: String, modifier: Modifier, click: () -> Unit) {
    IconButton(onClick = click, modifier = modifier, colors = IconButtonDefaults.iconButtonColors(
        containerColor = Color.Black.copy(alpha = .24f), contentColor = Color.White)) {
        Icon(painterResource(icon), label, Modifier.fillMaxSize(.6f))
    }
}

@Composable
private fun Skip(player: Player, delta: Long, show: () -> Unit) {
    val label = LocalContext.current.ui(if (delta < 0) "快退 10 秒" else "快进 10 秒")
    TextButton(onClick = {
        val duration = player.duration
        if (duration > 0 || delta < 0) {
            player.seekTo((player.currentPosition + delta).coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
            show()
        }
    }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White), modifier = Modifier.semantics { contentDescription = label }) { Text(if (delta < 0) "-10s" else "+10s") }
}

internal fun remainingClock(duration: Long, position: Long): String =
    if (duration <= 0) "--:--" else "-" + playbackClock(duration - position.coerceIn(0L, duration))

internal fun playbackClock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Timeline(player: Player, audio: Boolean, compact: Boolean = false, drag: (Boolean) -> Unit) {
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var buffered by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    var enabled by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (isActive) {
            duration = player.duration.coerceAtLeast(0)
            position = player.currentPosition
            enabled = duration > 0 && player.isCurrentMediaItemSeekable
            buffered = if (duration == 0L) 0f else (player.bufferedPosition.toFloat() / duration).coerceIn(0f, 1f)
            delay(if (player.isPlaying) 200 else 500)
        }
    }
    val target = seeking?.let { (duration * it.toDouble()).toLong() } ?: position
    val elapsed = playbackClock(target)
    val remaining = remainingClock(duration, target)
    val videoPlayer = if (audio) null else player as? androidx.media3.exoplayer.ExoPlayer
    DisposableEffect(videoPlayer) {
        onDispose { videoPlayer?.setScrubbingModeEnabled(false) }
    }
    val style = if (compact) MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp) else MaterialTheme.typography.labelMedium
    val color = if (audio) MaterialTheme.colorScheme.onSurface else Color.White
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (compact || !audio) Text(elapsed, color = color, style = style, maxLines = 1)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            val progress = seeking ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val accent = if (audio) MaterialTheme.colorScheme.primary else Color.White
            Slider(value = progress, modifier = Modifier.fillMaxWidth().height(if (compact) 20.dp else 48.dp),
                onValueChange = { fraction ->
                    if (seeking == null) {
                        drag(true)
                        videoPlayer?.setScrubbingModeEnabled(true)
                    }
                    seeking = fraction
                    videoPlayer?.seekTo((duration * fraction.toDouble()).toLong())
                }, enabled = enabled,
                thumb = {
                    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                        if (enabled) Box(Modifier.size(if (seeking == null) 11.dp else 16.dp).background(accent, CircleShape))
                    }
                },
                track = {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(color.copy(alpha = .18f))) {
                        Box(Modifier.fillMaxWidth(buffered).fillMaxHeight().background(color.copy(alpha = .32f)))
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent, CircleShape))
                    }
                },
                onValueChangeFinished = {
                    videoPlayer?.setScrubbingModeEnabled(false)
                    seeking?.let { if (duration > 0) { position = (duration * it.toDouble()).toLong(); player.seekTo(position) } }
                    seeking = null
                    drag(false)
                })
        }
        if (compact || !audio) Text(remaining, color = color, style = style, maxLines = 1)
    }
    if (audio && !compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(elapsed, color = color, style = style)
        Text(remaining, color = color, style = style)
    }
}
