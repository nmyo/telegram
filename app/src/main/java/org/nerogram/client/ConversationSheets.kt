package org.nerogram.client

import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Date
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

private fun Screen.inChat(accountId: Int, chatId: Long) = account == accountId && selected?.id == chatId
private fun Message.pinDestination() = pinTargetId.takeIf { it != 0L } ?: id
private fun Message.firstCaptionLine() = bubbleContent().text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }

@Composable
private fun ConversationSheet(
    close: () -> Unit,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val progress = remember { Animatable(if (context.motionEnabled()) 0f else 1f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(280)) }
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize().graphicsLayer {
        translationX = 24.dp.toPx() * (1f - progress.value)
        alpha = progress.value
    }) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).heightIn(min = 56.dp).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close) {
                    Icon(painterResource(R.drawable.ic_menu_revert), context.ui("返回"), tint = colors.onSurface)
                }
                header()
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { content() }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChatSearchField(query: String, change: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus) {
        if (query.isNotEmpty()) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(colors.background)
        .heightIn(min = 42.dp).clickable { focus.requestFocus(); keyboard?.show() }.padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_menu_search), null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        InterceptPlatformTextInput(interceptor = { request, next ->
            next.startInputMethod(PlatformTextInputMethodRequest { info ->
                request.createInputConnection(info).also {
                    info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            })
        }) {
            BasicTextField(query, change, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground),
                cursorBrush = SolidColor(colors.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }), decorationBox = { field ->
                    Box {
                        if (query.isEmpty()) Text(context.ui("搜索消息"), color = colors.onSurfaceVariant)
                        field()
                    }
                })
        }
        if (query.isNotEmpty()) {
            val clear = context.ui("清除")
            IconButton(onClick = { change(""); focus.requestFocus(); keyboard?.show() },
                modifier = Modifier.size(40.dp).semantics { contentDescription = clear }) {
                Text("×", fontSize = 20.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}

internal class ChatSearchState {
    var query by mutableStateOf("")
    var completedQuery: String? = null
    var results by mutableStateOf(emptyList<Message>())
    val list = androidx.compose.foundation.lazy.LazyListState()
}

@Composable
internal fun ChatSearch(client: Client, chatId: Long, search: ChatSearchState, jump: (Long) -> Unit, close: () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val account = remember(client, chatId) { client.state.value.account }
    if (!state.inChat(account, chatId)) return
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismiss = { keyboard?.hide(); close() }
    val query = search.query
    val results = search.results
    var searching by remember(client, chatId) { mutableStateOf(false) }
    var completed by remember(client, chatId) { mutableStateOf(false) }
    LaunchedEffect(client, chatId, query) {
        val term = query.trim()
        if (term == search.completedQuery) {
            completed = true
            return@LaunchedEffect
        }
        search.completedQuery = null
        search.results = emptyList()
        search.list.scrollToItem(0)
        delay(300)
        if (!client.state.value.inChat(account, chatId)) return@LaunchedEffect
        searching = term.isNotEmpty()
        completed = false
        if (!searching) {
            return@LaunchedEffect
        }
        val found = suspendCancellableCoroutine<List<Message>> { continuation ->
            client.searchChatMessages(chatId, term, 0L) { messages, _ -> continuation.resume(messages) }
        }
        if (client.state.value.inChat(account, chatId)) {
            search.results = found
            search.completedQuery = term
            completed = true
            searching = false
        }
    }
    ConversationSheet(dismiss, { ChatSearchField(query) { search.query = it } }) {
        MessageResults(results, list = search.list, onClick = { message ->
            if (client.state.value.inChat(account, chatId)) {
                keyboard?.hide()
                jump(message.id)
            }
        })
        when {
            searching -> SheetHint(context.ui("正在搜索…"))
            !completed -> SheetHint(context.ui("输入关键词搜索聊天记录"))
            results.isEmpty() -> SheetHint(context.ui("没有匹配的消息"))
        }
    }
}

@Composable
internal fun PinnedList(
    client: Client, pictures: Pictures, chatId: Long, jump: (Long) -> Unit,
    onSelect: (Message) -> Unit, close: () -> Unit
) {
    val state by client.state.collectAsStateWithLifecycle()
    val account = remember(client, chatId) { client.state.value.account }
    if (!state.inChat(account, chatId)) return
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(chatId) { keyboard?.hide() }
    val pins = state.pinnedMessages
    ConversationSheet(close, {
        Text(context.ui("置顶消息") + if (pins.isEmpty()) "" else " (${pins.size})",
            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium,
            fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }) {
        if (pins.isEmpty()) SheetHint(context.ui("暂无置顶消息"))
        else MessageResults(pins, pictures, unpin = { message ->
            if (client.state.value.inChat(account, chatId)) client.pinMessage(chatId, message.id, false)
        }) { message ->
            if (client.state.value.inChat(account, chatId)) {
                onSelect(message)
                close()
                jump(message.pinDestination())
            }
        }
    }
}

@Composable
private fun SheetHint(text: String) {
    Text(text, Modifier.padding(12.dp, 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium)
}

internal fun Context.pinKind(kind: MediaKind) = ui(when (kind) {
    MediaKind.PHOTO -> "图片"
    MediaKind.VIDEO -> "视频"
    MediaKind.AUDIO -> "音频"
    MediaKind.VOICE -> "语音"
    MediaKind.DOCUMENT -> "文件"
    MediaKind.STICKER -> "贴纸"
})

private fun Context.resultPreview(message: Message, pinned: Boolean): String {
    message.firstCaptionLine()?.let { return it }
    val media = message.attachment ?: return ui("消息")
    if (!pinned) return media.name.ifBlank { ui("媒体") }
    return when (media.kind) {
        MediaKind.DOCUMENT, MediaKind.AUDIO -> media.name.ifBlank { pinKind(media.kind) }
        else -> pinKind(media.kind)
    }
}

private fun Context.resultMeta(message: Message, pinned: Boolean, preview: String) = buildList {
    if (pinned) message.attachment?.let { media ->
        add(pinKind(media.kind))
        if (media.kind == MediaKind.DOCUMENT && media.name.isNotBlank() && media.name != preview) add(media.name)
        val seconds = media.duration
        if (seconds > 0 && media.kind in setOf(MediaKind.VIDEO, MediaKind.AUDIO, MediaKind.VOICE)) {
            add(if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
                else "%d:%02d".format(seconds / 60, seconds % 60))
        }
        if (media.bytes > 0) add(Formatter.formatShortFileSize(this@resultMeta, media.bytes))
    }
    if (message.sender.isNotBlank()) add(message.sender)
    add(DateFormat.format("yyyy-MM-dd HH:mm", Date(message.date * 1000L)).toString())
}.joinToString(" · ")

@Composable
private fun MessageResults(
    messages: List<Message>, pictures: Pictures? = null, unpin: ((Message) -> Unit)? = null,
    list: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onClick: (Message) -> Unit
) {
    val context = LocalContext.current
    val pinned = pictures != null
    val inset = remember(context) {
        if (context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getInt("density", 0) == 1) 68.dp else 78.dp
    }
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = inset), thickness = 0.dp)
            Row(Modifier.fillMaxWidth().clickable { onClick(message) }
                .padding(if (pinned) 12.dp else 14.dp, if (pinned) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (pictures != null) PinThumbnail(pictures, message.attachment, false)
                val preview = context.resultPreview(message, pinned)
                Column(Modifier.weight(1f).padding(horizontal = if (pinned) 12.dp else 0.dp)) {
                    Text(preview, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(context.resultMeta(message, pinned, preview), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (unpin != null) FilledTonalButton(onClick = { unpin(message) },
                    contentPadding = PaddingValues(horizontal = 12.dp), colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) {
                    Text(context.ui("取消置顶"), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PinThumbnail(pictures: Pictures, media: Attachment?, compact: Boolean) {
    val kind = media?.kind
    val colors = MaterialTheme.colorScheme
    val symbol = when (kind) {
        MediaKind.PHOTO -> "▧"
        MediaKind.VIDEO -> "▶"
        MediaKind.AUDIO, MediaKind.VOICE -> ""
        MediaKind.DOCUMENT -> "▤"
        MediaKind.STICKER -> "◈"
        null -> ""
    }
    Box(Modifier.size(if (compact) 32.dp else 58.dp).clip(RoundedCornerShape(if (compact) 8.dp else 14.dp))
        .background(colors.primaryContainer), contentAlignment = Alignment.Center) {
        if (media == null) {
            Icon(painterResource(R.drawable.ic_chat_pin), null, Modifier.size(18.dp), tint = colors.onPrimaryContainer)
        } else {
            val icon = Modifier.padding(bottom = if (compact) 0.dp else 12.dp)
            if (kind == MediaKind.AUDIO || kind == MediaKind.VOICE) {
                Icon(painterResource(if (kind == MediaKind.AUDIO) R.drawable.ic_audio else R.drawable.ic_media_play),
                    null, icon.size(if (compact) 22.dp else 28.dp), tint = colors.onPrimaryContainer)
            } else Text(symbol, icon, color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = if (compact) 15.sp else 22.sp)
            if (!media.spoiler && media.previewId > 0) {
                val edge = if (compact) 80 else 160
                key(pictures, media.previewId, edge) {
                    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
                        value = pictures.load(media.previewId, edge)?.asImageBitmap()
                    }
                    image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
            }
            if (!compact) Text(LocalContext.current.pinKind(media.kind), Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 3.dp).background(colors.inverseSurface, RoundedCornerShape(8.dp)).padding(4.dp, 1.dp),
                color = colors.inverseOnSurface, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
        }
    }
}

private fun Screen.bannerPins(id: Long, hidden: Long): List<Message> {
    if (selected?.id != id || selected.kind == ChatKind.SECRET || pinnedMessages.singleOrNull()?.id == hidden) return emptyList()
    return pinnedMessages
}

@Composable
internal fun PinnedBanner(
    client: Client, pictures: Pictures, id: Long, visible: Set<Long>, jump: (Long) -> Unit,
    showList: ((Message) -> Unit) -> Unit
) {
    val state by client.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("display", Context.MODE_PRIVATE) }
    val account = state.account
    var hidden by remember(prefs, account, id) { mutableLongStateOf(prefs.getLong("pin_$id", 0L)) }
    val pins = state.bannerPins(id, hidden)
    if (pins.isEmpty()) return
    var index by remember(client, account, id) { mutableIntStateOf(0) }
    val position = index.coerceIn(0, pins.lastIndex)
    LaunchedEffect(visible, pins, account, id) {
        val match = pins.indexOfFirst { it.id in visible || it.pinTargetId in visible }
        index = if (match >= 0) match else position
    }
    val pin = pins[position]
    val source = if (pin.pinTargetId != 0L) state.messages.firstOrNull { it.id == pin.pinTargetId } ?: pin else pin
    val preview = source.firstCaptionLine() ?: source.attachment?.let { media ->
        media.name.ifBlank { if (media.kind == MediaKind.DOCUMENT) context.ui("附件") else context.pinKind(media.kind) }
    } ?: context.ui("置顶消息")
    val colors = MaterialTheme.colorScheme
    val multiple = pins.size > 1
    var confirming by remember(client, account, id, pin.id, multiple) { mutableStateOf(false) }
    fun currentPins(): List<Message> {
        val latest = client.state.value
        return if (latest.account == account) latest.bannerPins(id, hidden) else emptyList()
    }
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow).clickable {
        val current = currentPins()
        if (current.isNotEmpty()) {
            val start = index.coerceIn(0, current.lastIndex)
            index = if (current[start].pinDestination() in visible) (start + 1) % current.size else start
            jump(current[index].pinDestination())
        }
    }.padding(12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(3.dp, 32.dp).background(colors.primary))
        Spacer(Modifier.width(8.dp))
        key(account, id) { PinThumbnail(pictures, source.attachment, true) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(context.ui("置顶消息") + if (multiple) " · ${position + 1}/${pins.size}" else "",
                color = colors.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(preview.take(120), style = MaterialTheme.typography.bodySmall, color = colors.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (multiple) {
            val description = context.ui("全部置顶消息")
            FilledTonalIconButton(onClick = {
                showList { selected ->
                    val match = currentPins().indexOfFirst { it.id == selected.id }
                    if (match >= 0) index = match
                }
            }) {
                Icon(painterResource(R.drawable.ic_pin_list), contentDescription = description)
            }
        } else {
            val description = context.ui("取消置顶")
            FilledTonalIconButton(onClick = { confirming = true }, modifier = Modifier.semantics { contentDescription = description }) {
                Text("×", fontSize = 22.sp)
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(context.ui("取消置顶")) },
        text = { Text(context.ui("从置顶消息中移除这条消息？")) },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                if (currentPins().singleOrNull()?.id == pin.id) {
                    hidden = pin.id
                    prefs.edit().putLong("pin_$id", pin.id).apply()
                    client.pinMessage(id, pin.id, false)
                }
            }) { Text(context.ui("移除")) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(context.ui("取消")) } }
    )
}
