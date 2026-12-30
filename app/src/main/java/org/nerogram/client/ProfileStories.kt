package org.nerogram.client

import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal data class ProfileStory(val id: Int, val media: Attachment?, val caption: String)

internal fun JSONObject.profileStories(): List<ProfileStory> {
    val list = optJSONArray("stories") ?: return emptyList()
    return (0 until list.length()).mapNotNull { index ->
        val story = list.optJSONObject(index) ?: return@mapNotNull null
        val id = story.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
        val content = story.optJSONObject("content")
        val media = when (content?.type) {
            "storyContentPhoto" -> td("messagePhoto", "photo" to content.getJSONObject("photo")).attachment()
            "storyContentVideo" -> td("messageVideo", "video" to content.getJSONObject("video")).attachment()
            else -> null
        }
        ProfileStory(id, media, story.optJSONObject("caption")?.optString("text").orEmpty())
    }
}

@Composable
internal fun ProfileStories(client: Client, pictures: Pictures, account: Int, header: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var archived by remember { mutableStateOf(false) }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val scope = rememberCoroutineScope()
    var stories by remember(archived) { mutableStateOf(emptyList<ProfileStory>()) }
    var loading by remember(archived) { mutableStateOf(false) }
    var failed by remember(archived) { mutableStateOf(false) }
    var more by remember(archived) { mutableStateOf(false) }
    var selected by remember(archived) { mutableStateOf<ProfileStory?>(null) }
    fun load() {
        if (loading) return
        loading = true
        failed = false
        val cursor = stories.lastOrNull()?.id ?: 0
        client.ownStories(account, archived, cursor) { response ->
            scope.launch {
                loading = false
                failed = response.type != "stories"
                if (!failed) {
                    val page = response.profileStories()
                    val next = (stories + page).distinctBy { it.id }
                    more = next.size > stories.size && next.size < response.optInt("total_count")
                    stories = next
                }
            }
        }
    }
    LaunchedEffect(archived) { load() }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(span = full) { Column(Modifier.fillMaxWidth(), content = header) }
        item(span = full) {
            Row(Modifier.padding(vertical = 10.dp).background(colors.surfaceContainer, CircleShape).padding(4.dp)) {
                listOf("动态", "已归档的动态").forEachIndexed { index, title ->
                    val active = archived == (index == 1)
                    val source = pressSource()
                    Surface(selected = active, onClick = { archived = index == 1 }, interactionSource = source,
                        modifier = Modifier.weight(1f).pressMotion(source),
                        shape = CircleShape, color = actionColor(if (active) colors.secondaryContainer else colors.surfaceContainer),
                        contentColor = actionColor(if (active) colors.onSecondaryContainer else colors.onSurfaceVariant)) {
                        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                            Text(context.ui(title), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        items(stories, key = { it.id }) { story ->
            val media = story.media
            val preview = media?.previewId?.takeIf { it > 0 } ?: media?.takeIf { it.kind == MediaKind.PHOTO }?.fileId ?: 0
            val policy = context.autoMedia(account)
            Picture(pictures, account, if (policy.enabled && policy.stories) preview else 0, 320, Modifier.fillMaxWidth().aspectRatio(.75f)
                .background(colors.surfaceContainer).clickable { selected = story }) {
                Icon(painterResource(R.drawable.ic_menu_gallery), context.ui("动态"))
            }
        }
        item(span = full) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                when {
                    loading -> CircularProgressIndicator()
                    failed || more -> TextButton({ load() }) { Text(context.ui(if (failed) "重试" else "加载更多")) }
                    stories.isEmpty() -> Text(context.ui(if (archived) "暂无归档动态" else "暂无贴文"),
                        style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    selected?.let { story ->
        Dialog({ selected = null }) {
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    val media = story.media
                    when (media?.kind) {
                        MediaKind.PHOTO -> Picture(pictures, account, media.fileId, AVATAR_EDGE,
                            Modifier.fillMaxWidth().aspectRatio(.6f), false) { CircularProgressIndicator() }
                        MediaKind.VIDEO -> StoryVideo(client, account, media)
                        else -> Text(context.ui("暂不支持此动态"), Modifier.padding(16.dp))
                    }
                    if (story.caption.isNotBlank()) Text(story.caption, Modifier.padding(12.dp))
                    TextButton({ selected = null }) { Text(context.ui("返回")) }
                }
            }
        }
    }
}

@Composable
private fun StoryVideo(client: Client, account: Int, media: Attachment) {
    val context = LocalContext.current
    val path by produceState<String?>(null, account, media.fileId) {
        value = withContext(Dispatchers.IO) { client.resolve(account, media.fileId, 24) }.orEmpty()
    }
    val file = path
    if (file == null) { CircularProgressIndicator(); return }
    if (file.isEmpty()) { Text(context.ui("加载失败")); return }
    val player = remember(file) { ExoPlayer.Builder(context).build().apply {
        setMediaItem(MediaItem.fromUri(Uri.fromFile(File(file))))
        prepare()
    } }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleResumeEffect(player) {
        player.play()
        onPauseOrDispose { player.pause() }
    }
    val ratio = if (media.width > 0 && media.height > 0) media.width.toFloat() / media.height else .5625f
    AndroidExternalSurface(Modifier.fillMaxWidth().aspectRatio(ratio).clickable {
        if (player.playWhenReady) player.pause() else player.play()
    }, isSecure = true) {
        onSurface { surface, _, _ ->
            player.setVideoSurface(surface)
            surface.onDestroyed { player.clearVideoSurface(surface) }
        }
    }
}
