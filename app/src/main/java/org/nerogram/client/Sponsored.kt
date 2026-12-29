package org.nerogram.client

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.launch

internal fun Modifier.adVisibility(change: (Boolean) -> Unit) = composed {
    val focus = LocalWindowInfo.current.isWindowFocused
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var full by remember { mutableStateOf(false) }
    val callback by rememberUpdatedState(change)
    val visible = full && focus && lifecycle == Lifecycle.State.RESUMED
    LaunchedEffect(visible) {
        if (visible) withFrameNanos { }
        callback(visible)
    }
    onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        val size = coordinates.size
        full = size.width > 0 && size.height > 0 && bounds.width >= size.width - .5f && bounds.height >= size.height - .5f
    }
}

@Composable
internal fun SponsorLink(client: Client, url: String, clear: () -> Unit) {
    val context = LocalContext.current
    val target = webUrl(url)
    fun launch() {
        clear()
        if (target == null) return
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addCategory(Intent.CATEGORY_BROWSABLE)) }
            .onFailure { Toast.makeText(context, context.ui("无法打开链接"), Toast.LENGTH_SHORT).show() }
    }
    val host = target?.let { Uri.parse(it).host?.lowercase() }
    if (host == null) {
        LaunchedEffect(url) { clear() }
    } else if (listOf("telegram.org", "telegram.me", "telegram.dog", "t.me", "telegra.ph", "graph.org", "fragment.com", "telesco.pe", "te.legra.ph").any { host == it || host.endsWith(".$it") }) {
        val scope = rememberCoroutineScope()
        LaunchedEffect(url) { client.sponsorLink(url) { scope.launch { launch() } } }
    } else AlertDialog(onDismissRequest = clear, title = { Text(context.ui("打开链接")) }, text = { Text(target) },
        confirmButton = { TextButton(::launch) { Text(context.ui("打开")) } },
        dismissButton = { TextButton(clear) { Text(context.ui("取消")) } })
}

@Composable
internal fun SponsorInfo(sponsor: String, additional: String) {
    val info = listOf(sponsor, additional).filter(String::isNotBlank).joinToString("\n")
    if (info.isBlank()) return
    var show by remember(info) { mutableStateOf(false) }
    val context = LocalContext.current
    val label = context.ui("赞助商信息")
    TextButton({ show = true }) { Text(label) }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text(label) },
        text = { Text(info) }, confirmButton = { TextButton({ show = false }) { Text(context.ui("关闭")) } })
}

@Composable
internal fun SponsorImage(pictures: Pictures, file: Int, modifier: Modifier, edge: Int = 128) {
    if (file <= 0) return
    val image by produceState<android.graphics.Bitmap?>(null, file) { value = pictures.load(file, edge) }
    image?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) } ?: Spacer(modifier)
}

@Composable
internal fun Sponsor(client: Client, pictures: Pictures, chat: Long, ad: SponsoredMessage,
                     report: (SponsoredMessage) -> Unit, readable: Boolean, viewed: () -> Unit) {
    val ctx = LocalContext.current
    var url by remember(ad.id) { mutableStateOf("") }
    var fullscreen by remember(ad.id) { mutableStateOf(false) }
    val media = ad.body?.attachment
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(visible, readable) { if (visible && readable) viewed() }
    val accent = listOf(0xffcc4444, 0xffcc7200, 0xff9966cc, 0xff358841, 0xff008888, 0xff277cca, 0xffbb4884)
        .getOrNull(ad.accent)?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
    fun open(isMedia: Boolean = false, link: String = ad.sponsorUrl) {
        client.clickSponsored(chat, ad.id, isMedia, fullscreen)
        url = link
    }
    if (url.isNotBlank()) SponsorLink(client, url) { url = "" }
    if (fullscreen && media != null) Dialog({ fullscreen = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        val player = remember { ExoPlayer.Builder(ctx).build() }
        val scope = rememberCoroutineScope()
        DisposableEffect(player) { onDispose { player.release() } }
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            AndroidExternalSurface(Modifier.weight(1f).fillMaxWidth()) {
                onSurface { surface, _, _ ->
                    player.setVideoSurface(surface)
                    scope.launch {
                        val path = client.resolve(client.state.value.account, media.fileId, 24) ?: return@launch
                        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(java.io.File(path))))
                        player.prepare(); player.play()
                    }
                }
            }
            Row { TextButton({ open(true) }) { Text(ad.buttonText.ifBlank { ad.title }) }
                TextButton({ fullscreen = false }) { Text(ctx.ui("关闭")) } }
        }
    }
    Card({ open() }, Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.background(accent.copy(alpha = .08f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Column(Modifier.fillMaxWidth().adVisibility { visible = it }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SponsorImage(pictures, ad.avatar, Modifier.padding(end = 8.dp).size(36.dp).clip(CircleShape))
                    Text(ctx.ui(if (ad.isRecommended) "推荐" else "赞助") + " · " + ad.title,
                        color = accent, style = MaterialTheme.typography.titleSmall)
                }
                if (media != null) Box(Modifier.fillMaxWidth().height(150.dp).clickable {
                    if (ad.videoWithSound) {
                        client.clickSponsored(chat, ad.id, true, false)
                        fullscreen = true
                    } else open(true)
                }, contentAlignment = Alignment.Center) {
                    SponsorImage(pictures, if (media.kind == MediaKind.PHOTO) media.fileId else media.previewId,
                        Modifier.fillMaxSize(), 640)
                    if (media.kind == MediaKind.VIDEO) Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_media_play),
                        ctx.ui("播放"), Modifier.size(42.dp), tint = Color.White)
                }
                if (ad.body != null) MessageText(ad.body.copy(sponsored = ad), MaterialTheme.typography.bodyMedium) { link ->
                    open(link = webUrl(link.url) ?: ad.sponsorUrl)
                }
                else Text(ad.text)
                SponsorInfo(ad.sponsorName, ad.additionalInfo)
            }
            Row {
                TextButton({ open() }, Modifier.weight(1f)) { Text(ad.buttonText.ifBlank { ctx.ui("打开") }, color = accent) }
                if (ad.canBeReported) TextButton({ report(ad) }) { Text(ctx.ui("举报")) }
            }
        }
    }
}
