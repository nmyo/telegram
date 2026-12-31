package org.nerogram.client

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

@Composable
internal fun ForwardSheet(client: Client, state: Screen, pictures: Pictures, source: Long,
                          close: () -> Unit, multiple: Boolean = true, send: (Set<Long>) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    val folders = remember(state.account, state.folders) {
        ctx.orderedFolders(state).ifEmpty { listOf(ChatFolder(0, "全部")) }
    }
    val pager = rememberPagerState(initialPage = folders.indexOfFirst { it.id == 0 }.coerceAtLeast(0)) { folders.size }
    val scope = rememberCoroutineScope()
    val motion = ctx.motionEnabled()
    val lists = remember(state.account, folders) { folders.associate { it.id to LazyListState() } }
    var chosen by remember { mutableStateOf(emptySet<Long>()) }
    val term = query.trim()
    fun toggle(id: Long) {
        if (multiple && id != source) chosen = if (id in chosen) chosen - id else chosen + id
    }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().pageEntrance(source)) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(painterResource(R.drawable.ic_player_back), ctx.ui("返回")) }
                    Text(ctx.ui("转发到") + "…", style = MaterialTheme.typography.titleLarge)
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    singleLine = true, shape = CircleShape, leadingIcon = { Icon(painterResource(R.drawable.ic_menu_search), null) },
                    placeholder = { Text(ctx.ui("搜索会话")) })
                if (term.isEmpty()) {
                    if (folders.size > 1) FolderStrip(folders, folders[pager.currentPage.coerceIn(folders.indices)].id, motion,
                        onSelect = { id ->
                            val page = folders.indexOfFirst { it.id == id }
                            scope.launch {
                                when {
                                    page == pager.settledPage && !pager.isScrollInProgress -> lists.getValue(id).scrollToItem(0)
                                    motion -> pager.animateScrollToPage(page)
                                    else -> pager.scrollToPage(page)
                                }
                            }
                        })
                    HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { folders[it].id }) { page ->
                        val folder = folders[page].id
                        ForwardRecipients(client, state, pictures, folder, "", lists.getValue(folder), source, chosen, ::toggle, send)
                    }
                } else key(term) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ForwardRecipients(client, state, pictures, 0, term, rememberLazyListState(), source, chosen, ::toggle, send)
                    }
                }
                if (chosen.isNotEmpty()) Button({ send(chosen) }, Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(ctx.ui("发送到 %d 个会话").format(chosen.size))
                }
            }
        }
    }
}

@Composable
private fun ForwardRecipients(client: Client, state: Screen, pictures: Pictures, folder: Int, term: String,
                              list: LazyListState, source: Long, chosen: Set<Long>, toggle: (Long) -> Unit,
                              send: (Set<Long>) -> Unit) {
    val ctx = LocalContext.current
    var results by remember(folder, term) { mutableStateOf<List<Chat>?>(null) }
    LaunchedEffect(folder, term) {
        if (term.isNotEmpty()) delay(240)
        results = suspendCancellableCoroutine<List<Chat>> { task ->
            client.forwardChats(folder, term) { task.resume(it) }
        }
    }
    val saved = ctx.ui("我的收藏")
    val chats = remember(results, saved, term, folder, state.folder, state.chats, state.selfId) {
        val rows = (results ?: if (folder == state.folder) state.chats else emptyList()).filter {
            it.acceptsForward && (results != null || it.title.contains(term, true))
        }.toMutableList()
        val me = state.selfId
        if (me > 0 && (folder == 0 || rows.any { it.id == me }) &&
            (saved.contains(term, true) || rows.any { it.id == me })) {
            rows.removeAll { it.id == me }
            rows.add(0, Chat(me, saved, ctx.ui("转发到此以保存"), 0, 0))
        }
        rows
    }
    Box(Modifier.fillMaxSize()) {
        if (results != null && chats.isEmpty()) Text(ctx.ui("没有找到相关聊天"), Modifier.padding(20.dp))
        if (chats.isNotEmpty()) LazyColumn(Modifier.fillMaxSize(), state = list) {
            items(chats, key = { it.id }) { chat ->
                if (chosen.isEmpty() || chat.id != source) Box {
                    ChatListItem(chat, pictures, state.account, false, state.previews || chat.id == state.selfId,
                        chat.isMuted(state.mutedScopes), Modifier, { toggle(chat.id) }, saved = chat.id == state.selfId) {
                        if (chosen.isEmpty()) send(setOf(chat.id)) else toggle(chat.id)
                    }
                    if (chosen.isNotEmpty() && chat.id != source) SelectionMark(chat.id in chosen, Modifier.align(Alignment.BottomStart).padding(start = 45.dp, bottom = 6.dp))
                }
            }
        }
        if (results == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun ForwardPanel(client: Client, pictures: Pictures, state: Screen, draft: ForwardDraft, target: Long) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var panel by remember(draft, target) { mutableIntStateOf(0) }
    var edit by remember(draft, target) { mutableStateOf(draft) }
    val bubbles = remember(draft) { draft.items.conversationRows() }
    val count = bubbles.size
    val audio = draft.items.all { it.attachment?.kind == MediaKind.AUDIO }
    fun apply(next: ForwardDraft?, recipient: Long = target) {
        panel = 0
        client.changeForward(draft, next, recipient)
    }
    Row(Modifier.fillMaxWidth().pageEntrance(target, popup = true).padding(horizontal = 10.dp).clip(MaterialTheme.shapes.large)
        .background(colors.surfaceContainerHigh).clickable(enabled = !state.sending) { edit = draft; panel = 2 },
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_forward_selection), null, Modifier.padding(12.dp), tint = colors.primary)
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(ctx.ui(if (audio) "转发 %d 个音频文件" else "转发 %d 条消息").format(if (audio) draft.items.size else count), color = colors.primary)
            Text(if (draft.copy) ctx.ui("已隐藏发送者") else ctx.ui("来自 %s").format(draft.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton({ panel = 1 }, enabled = !state.sending) { Icon(painterResource(R.drawable.ic_audio_close), ctx.ui("取消转发")) }
    }
    when (panel) {
        1 -> AlertDialog(onDismissRequest = { panel = 0 }, title = { Text(ctx.ui("转发 %d 条消息").format(count)) },
            text = { Text(ctx.ui("如何处理来自 %s 的消息？").format(draft.title)) }, confirmButton = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton({ edit = draft; panel = 2 }) { Text(ctx.ui("显示转发选项")) }
                    TextButton({ apply(null) }) { Text(ctx.ui("取消转发"), color = colors.error) }
                }
            })
        2 -> Dialog({ panel = 0 }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxWidth().pageEntrance(Unit, popup = true).safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().panelSize().padding(12.dp)) {
                        Text(ctx.ui("转发 %d 条消息").format(edit.items.conversationRows().size), style = MaterialTheme.typography.titleMedium)
                        Text(ctx.ui(if (edit.copy) "已隐藏发送者" else "接收者将看到转发来源"), style = MaterialTheme.typography.bodySmall)
                        bubbles.forEach { bubble ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(colors.primaryContainer,
                                MaterialTheme.shapes.large).padding(12.dp)) {
                                val first = bubble.first()
                                if (!edit.copy) Text(first.forwardFrom.ifBlank { first.sender.ifBlank { draft.title } }, color = colors.primary)
                                bubble.forEach { message ->
                                    val selected = message in edit.items
                                    Row(Modifier.fillMaxWidth().clickable {
                                        val keep = if (selected) edit.items - message else edit.items + message
                                        edit = edit.copy(items = draft.items.filter { it in keep })
                                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                        SelectionMark(selected)
                                        Column(Modifier.padding(start = 8.dp).weight(1f)) {
                                            message.attachment?.let { media ->
                                                Text(media.name.ifBlank { ctx.pinKind(media.kind) }, style = MaterialTheme.typography.titleSmall)
                                                if (media.duration > 0) Text("%d:%02d".format(media.duration / 60, media.duration % 60))
                                            }
                                            val body = message.bubbleContent().text
                                            if (body.isNotBlank() && (!edit.removeCaption || message.attachment == null)) Text(body)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Surface(shape = MaterialTheme.shapes.large) {
                    Column(Modifier.width(IntrinsicSize.Max).padding(6.dp)) {
                        TextButton({ edit = edit.copy(copy = !edit.copy, removeCaption = false) }) {
                            Icon(painterResource(R.drawable.ic_menu_myplaces), null, Modifier.padding(end = 12.dp))
                            Text(ctx.ui(if (edit.copy) "显示发送者名称" else "隐藏发送者名称"))
                        }
                        if (draft.items.any { it.attachment != null && it.bubbleContent().text.isNotBlank() })
                            TextButton({ edit = edit.copy(copy = true, removeCaption = !edit.removeCaption) }) {
                                Icon(painterResource(R.drawable.ic_menu_agenda), null, Modifier.padding(end = 12.dp))
                                Text(ctx.ui(if (edit.removeCaption) "显示说明" else "隐藏说明"))
                            }
                        TextButton({ panel = 3 }, enabled = edit.items.isNotEmpty()) {
                            Icon(painterResource(R.drawable.ic_people), null, Modifier.padding(end = 12.dp))
                            Text(ctx.ui("修改收件人"))
                        }
                        HorizontalDivider()
                        TextButton({ apply(edit) }, enabled = edit.items.isNotEmpty()) {
                            SelectionMark(true, Modifier.padding(end = 12.dp))
                            Text(ctx.ui("应用更改"))
                        }
                        TextButton({ apply(null) }) {
                            Icon(painterResource(R.drawable.ic_menu_delete), null, Modifier.padding(end = 12.dp), tint = colors.error)
                            Text(ctx.ui("取消转发"), color = colors.error)
                        }
                    }
                }
            }
        }
        3 -> ForwardSheet(client, state, pictures, draft.source, { panel = 2 }, false) { apply(edit, it.single()) }
    }
}
