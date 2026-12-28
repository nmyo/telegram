package org.nerogram.client

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// The host knows about pending sends, navigation and Activity teardown.
internal val LocalComposerCanSend = staticCompositionLocalOf<(Long) -> Boolean> { { true } }

private fun Screen.allowsInput(accountId: Int, id: Long): Boolean {
    val chat = selected ?: return false
    return account == accountId && auth == Auth.READY && chat.id == id && !sending &&
        (chat.kind != ChatKind.CHANNEL || chat.canSend) &&
        (chat.kind != ChatKind.SECRET || chat.secretState == SecretState.READY)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetPanel(close: () -> Unit, composer: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    if (composer) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) { keyboard?.hide() }
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = composer),
        containerColor = MaterialTheme.colorScheme.surface,
        content = content
    )
}

@Composable
internal fun ActionSheet(title: String, items: List<String>, destructive: Int, choose: (Int) -> Unit, close: () -> Unit) {
    SheetPanel(close, composer = false) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                Text(title, Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            itemsIndexed(items) { index, name ->
                Box(Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    .clickable(role = Role.Button) { close(); choose(index) }
                    .padding(horizontal = 20.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    Text(name, fontSize = 16.sp, color = if (index == destructive) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

private val emojiSymbols = "😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😋 😜 🤪 🤗 🤔 🤫 🤭 😎 🥳 😏 😒 😔 🥺 😢 😭 😤 😡 🤯 😱 😴 🤤 😷 🤝 👍 👎 👏 🙌 👋 💪 🙏 🤞 👌 ✌️ ❤️ 🧡 💛 💚 💙 💜 💔 💕 🔥 🎉 🎁 🌹 ✨ ⭐ 🌙 ☀️ 😺 🐶 🐼 🍀 ☕ 🍰 🚀 ✅ 💯".split(' ')

@Composable
internal fun EmojiSheet(draft: MessageDraft, stickers: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val client = (context.applicationContext as NeroApp).client
    val account = remember(draft) { client.state.value.account }
    val chat = remember(draft) { client.state.value.selected } ?: return
    val canSend = LocalComposerCanSend.current
    fun valid() = client.state.value.allowsInput(account, chat.id) && canSend(chat.id)
    SheetPanel(close) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / 46.dp).toInt().coerceIn(5, 10)
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) {
                emojiSymbols.chunked(columns).forEach { symbols ->
                    Row(Modifier.fillMaxWidth()) {
                        symbols.forEach { symbol ->
                            Box(Modifier.weight(1f).heightIn(min = 46.dp).clickable(role = Role.Button) {
                                if (valid()) draft.insert(symbol)
                            }, contentAlignment = Alignment.Center) {
                                Text(symbol, fontSize = 25.sp, maxLines = 1)
                            }
                        }
                        if (symbols.size < columns) Spacer(Modifier.weight((columns - symbols.size).toFloat()))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (chat.kind != ChatKind.SECRET) {
                        TextButton(onClick = {
                            close()
                            if (valid() && client.state.value.selected?.kind != ChatKind.SECRET) stickers()
                        }, modifier = Modifier.weight(1f)) { Text(context.ui("收藏贴纸")) }
                    }
                    Button(onClick = close, modifier = Modifier.weight(1f)) { Text(context.ui("完成")) }
                }
            }
        }
    }
}

private data class AttachmentOption(val title: String, val icon: String, val kind: MediaKind)

private val attachmentOptions = listOf(
    AttachmentOption("相册", "▧", MediaKind.PHOTO),
    AttachmentOption("文档", "▤", MediaKind.DOCUMENT),
    AttachmentOption("音频", "", MediaKind.AUDIO),
    AttachmentOption("语音", "≋", MediaKind.VOICE)
)

@Composable
internal fun AttachmentSheet(choose: (MediaKind) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    SheetPanel(close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) {
            Text(context.ui("发送附件（最多 %d MiB）").format(AttachmentPicker.LIMIT_MIB),
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth()) {
                attachmentOptions.forEach { option ->
                    Column(Modifier.weight(1f).clickable(role = Role.Button) { close(); choose(option.kind) }
                        .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                            if (option.kind == MediaKind.AUDIO) Icon(painterResource(R.drawable.ic_audio), null,
                                Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            else Text(option.icon, color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(context.ui(option.title), Modifier.padding(vertical = 6.dp), fontSize = 13.sp)
                    }
                }
            }
            Text(context.ui("相册可混选图片和视频，最多 10 项"), Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun StickerSheet(client: Client, pictures: Pictures, id: Long, close: () -> Unit) {
    val context = LocalContext.current
    val canSend = LocalComposerCanSend.current
    val account = remember(client, id) { client.state.value.account }
    val screen by client.state.collectAsStateWithLifecycle()
    val stickers = screen.stickers
    LaunchedEffect(client, id) { client.loadStickers() }
    SheetPanel(close) {
        Text(context.ui(if (stickers.isEmpty()) "收藏贴纸（暂无可选项）" else "发送收藏贴纸"),
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(stickers, key = { it.fileId }) { sticker ->
                val preview by produceState<android.graphics.Bitmap?>(null, pictures, account, sticker.fileId) {
                    value = pictures.load(sticker.fileId, 160)
                }
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                    close()
                    val current = client.state.value
                    if (current.allowsInput(account, id) && current.selected?.kind != ChatKind.SECRET &&
                        canSend(id) && sticker in current.stickers) client.sendSticker(id, sticker)
                }.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    preview?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(48.dp)) }
                    Text(sticker.emoji.ifBlank { context.ui("贴纸") }, fontSize = 24.sp)
                }
            }
        }
        TextButton(onClick = close, modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp)) {
            Text(context.ui("取消"))
        }
    }
}
