package org.nerogram.client

import android.Manifest.permission.*
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns as Columns
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class GalleryItem(val uri: Uri, val video: Boolean)

private fun recentMedia(context: Context): List<GalleryItem> {
    val result = mutableListOf<GalleryItem>()
    context.contentResolver.query(MediaStore.Files.getContentUri("external"),
        arrayOf(Columns._ID, Columns.MEDIA_TYPE), "${Columns.MEDIA_TYPE} IN (${Columns.MEDIA_TYPE_IMAGE},${Columns.MEDIA_TYPE_VIDEO})", null,
        "${Columns.DATE_ADDED} DESC, ${Columns._ID} DESC")?.use { rows ->
        while (result.size < 300 && rows.moveToNext()) {
            val video = rows.getInt(1) == Columns.MEDIA_TYPE_VIDEO
            val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            result.add(GalleryItem(ContentUris.withAppendedId(base, rows.getLong(0)), video))
        }
    }
    return result
}

@Suppress("DEPRECATION")
private fun Context.thumbnail(item: GalleryItem): ImageBitmap? {
    val id = ContentUris.parseId(item.uri)
    return when {
        Build.VERSION.SDK_INT >= 29 -> contentResolver.loadThumbnail(item.uri, Size(360, 360), null)
        item.video -> MediaStore.Video.Thumbnails.getThumbnail(contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        else -> MediaStore.Images.Thumbnails.getThumbnail(contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
    }?.asImageBitmap()
}

private val options = listOf(
    Triple("相册", R.drawable.ic_menu_gallery, MediaKind.PHOTO),
    Triple("文档", R.drawable.ic_menu_agenda, MediaKind.DOCUMENT),
    Triple("音频", R.drawable.ic_audio, MediaKind.AUDIO),
    Triple("语音", R.drawable.ic_chat_clip, MediaKind.VOICE)
)

@Composable
internal fun AttachmentSheet(choose: (MediaKind) -> Unit, preview: (List<Uri>) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val permissions = remember {
        when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
            else -> arrayOf(READ_EXTERNAL_STORAGE)
        }
    }
    var refresh by remember { mutableIntStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val allowed = remember(refresh) { permissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }
    var selected by remember { mutableStateOf(emptyList<Uri>()) }
    val media by produceState<List<GalleryItem>?>(null, refresh) {
        value = null
        val items = if (!allowed) emptyList() else withContext(Dispatchers.IO) {
            runCatching { recentMedia(context) }.getOrDefault(emptyList())
        }
        selected = selected.filter { uri -> items.any { it.uri == uri } }
        value = items
    }
    val colors = MaterialTheme.colorScheme
    val height = (LocalConfiguration.current.screenHeightDp * .53f).dp
    fun pick(kind: MediaKind) { close(); choose(kind) }
    SheetPanel(close) {
        Column(Modifier.fillMaxWidth().height(height)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(context.ui("发送附件（最多 %d MiB）").format(AttachmentPicker.LIMIT_MIB),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (selected.isNotEmpty()) Button({ close(); preview(selected) }) {
                    Text("${context.ui("下一步")}  ${selected.size}/10")
                } else TextButton({ pick(MediaKind.PHOTO) }) { Text(context.ui("系统相册")) }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val items = media
                when {
                    !allowed -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Icon(painterResource(R.drawable.ic_menu_gallery), null, Modifier.size(40.dp), colors.primary)
                        Text(context.ui("相册可混选图片和视频，最多 10 项"), style = MaterialTheme.typography.bodyMedium)
                        FilledTonalButton({ request.launch(permissions) }) { Text(context.ui("显示最近的照片和视频")) }
                    }
                    items == null -> CircularProgressIndicator()
                    items.isEmpty() -> Text(context.ui("暂无可显示的照片或视频"))
                    else -> LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(items, key = { it.uri.toString() }) { item ->
                            val position = selected.indexOf(item.uri) + 1
                            GalleryCell(item, position, position > 0 || selected.size < 10) {
                                selected = if (position > 0) selected - item.uri else selected + item.uri
                            }
                        }
                    }
                }
            }
            Surface(Modifier.padding(8.dp), shape = CircleShape, color = colors.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                    options.forEach { (title, icon, kind) ->
                        val album = kind == MediaKind.PHOTO
                        Surface({ pick(kind) }, Modifier.weight(1f), shape = CircleShape,
                            color = if (album) colors.secondaryContainer else Color.Transparent,
                            contentColor = if (album) colors.onSecondaryContainer else colors.onSurfaceVariant) {
                            Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(painterResource(icon), null, Modifier.size(22.dp))
                                Text(context.ui(title), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryCell(item: GalleryItem, position: Int, enabled: Boolean, toggle: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val bitmap by produceState<ImageBitmap?>(null, item) {
        value = withContext(Dispatchers.IO) { runCatching { context.thumbnail(item) }.getOrNull() }
    }
    val chosen = position > 0
    val label = context.ui(if (item.video) "视频" else "图片")
    Box(Modifier.aspectRatio(1f).background(colors.surfaceContainer)
        .clickable(enabled = enabled, role = Role.Checkbox, onClick = toggle)
        .semantics { contentDescription = label; selected = chosen }) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Text(label, Modifier.align(Alignment.Center))
        if (chosen) Box(Modifier.matchParentSize().border(3.dp, colors.primary))
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).border(2.dp, Color.White, CircleShape)
            .background(if (chosen) colors.primary else Color.Black.copy(alpha = .4f), CircleShape), Alignment.Center) {
            if (chosen) Text(position.toString(), color = colors.onPrimary, style = MaterialTheme.typography.labelMedium)
        }
        if (item.video) Icon(painterResource(R.drawable.ic_media_play), null,
            Modifier.align(Alignment.BottomStart).padding(6.dp).size(24.dp).background(Color.Black.copy(alpha = .5f), CircleShape), Color.White)
    }
}
