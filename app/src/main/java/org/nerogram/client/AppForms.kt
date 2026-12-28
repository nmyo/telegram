package org.nerogram.client

import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EditFields(
    title: String,
    fields: List<Pair<String, String>>,
    close: () -> Unit,
    save: (List<String>) -> String?
) {
    val context = LocalContext.current
    var values by rememberSaveable(title, fields) { mutableStateOf(fields.map { it.second }) }
    var error by remember(title, fields) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(context.ui(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    fields.forEachIndexed { index, (label, _) ->
                        OutlinedTextField(
                            value = values[index],
                            onValueChange = { text ->
                                values = values.toMutableList().also { it[index] = text }
                                error = null
                            },
                            label = { Text(context.ui(label)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                error?.let { Text(context.ui(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(context.ui("取消")) } },
        confirmButton = {
            TextButton(onClick = {
                error = save(values)
                if (error == null) close()
            }) { Text(context.ui("保存")) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PreviewSend(
    uris: List<Uri>,
    kind: MediaKind,
    close: () -> Unit,
    submit: (String) -> Unit
) {
    val context = LocalContext.current
    var caption by rememberSaveable(uris, kind) { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(uris) { index, uri ->
                    key(uri, kind) { AttachmentTile(index + 1, uri, kind) }
                }
            }
            OutlinedTextField(
                value = caption,
                onValueChange = { text ->
                    caption = text.take(1024).dropLastWhile { it.isHighSurrogate() }
                },
                placeholder = { Text(context.ui("添加说明…")) },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = {
                submit(caption)
                close()
            }, modifier = Modifier.fillMaxWidth()) {
                Text("${context.ui("发送")}  (${uris.size})")
            }
        }
    }
}

@Composable
private fun AttachmentTile(number: Int, uri: Uri, kind: MediaKind) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    var name by remember { mutableStateOf<String?>(null) }
    var thumbnail by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(resolver, uri, kind) {
        name = withContext(Dispatchers.IO) {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
        }
        if (Build.VERSION.SDK_INT >= 29 && kind == MediaKind.PHOTO) {
            thumbnail = withContext(Dispatchers.IO) {
                runCatching { resolver.loadThumbnail(uri, Size(320, 320), null).asImageBitmap() }.getOrNull()
            }
        }
    }
    Box(Modifier.size(134.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.background)) {
        thumbnail?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Text(
            "$number  ${name ?: context.ui("附件")}",
            modifier = Modifier.align(Alignment.BottomStart)
                .background(Color(0x88000000), RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
