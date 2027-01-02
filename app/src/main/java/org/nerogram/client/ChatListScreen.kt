package org.nerogram.client

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.nerogram.client.ui.MainMemory
import org.nerogram.client.ui.contacts.contactInitial

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatListScreen(client: Client, pictures: Pictures, memory: MainMemory, query: String?,
                            compact: Boolean, folders: List<ChatFolder>, motionEnabled: Boolean,
                            onFolderMenu: (ChatFolder, FolderAction) -> Unit,
                            onFolderOrder: (account: Int, original: List<ChatFolder>, moved: List<ChatFolder>) -> Unit,
                            proxy: () -> Unit, actions: (Chat) -> Unit, report: (Long) -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val search = query != null
    val viewedAds = remember(state.account, query) { mutableSetOf<Long>() }
    val unreadOnly = memory.unreadFolders[state.folder] == true
    val data = if (search) state.results else if (unreadOnly) state.chats.filter { it.unread > 0 || it.markedUnread } else state.chats
    val colors = MaterialTheme.colorScheme
    val folder = state.folder
    var swipePosition by remember(state.account, folders, folder, search, motionEnabled) { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()
    val list = if (search) memory.searchScroll(query.orEmpty().trim()) else key(folder) { rememberLazyListState() }
    val loading = if (search) state.searching || state.searchingMessages else state.busy
    val hits = if (search) state.messageResults else emptyList()
    if (!search) {
        LaunchedEffect(list, data.isNotEmpty()) {
            if (data.isNotEmpty()) memory.listAnchor?.let { (id, offset) ->
                val index = data.indexOfFirst { it.id == id }
                if (index >= 0) list.scrollToItem(index, offset)
                memory.listAnchor = null
            }
        }
        val nearEnd by remember(list) { derivedStateOf {
            val layout = list.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -10) >= layout.totalItemsCount - 6
        } }
        LaunchedEffect(folder, nearEnd, data.size, state.busy, state.hasMoreChats, state.error) {
            if ((nearEnd || data.isEmpty()) && state.hasMoreChats && !state.busy && state.error == null) client.loadChats()
        }
    }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), containerColor = colors.surface,
        topBar = {
            Column {
                if (search) ChatSearchField(client, query.orEmpty()) else {
                    TopAppBar(title = {
                        val title = state.connection.title?.let { context.ui(it) }
                            ?: context.applicationInfo.loadLabel(context.packageManager).toString()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.connection != Connection.READY && state.connection != Connection.WAITING) LoadingWheel()
                            val label = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            if (motionEnabled) AnimatedContent(title, label) { Text(it) } else Text(title, label)
                        }
                    }, actions = {
                        if (state.proxyEnabled) IconButton(proxy) {
                            val ready = state.connection == Connection.READY
                            Icon(painterResource(if (ready) R.drawable.ic_proxy_ready else R.drawable.ic_proxy_pending),
                                context.ui("代理设置") + " · " + context.ui(if (ready) "已连接" else "连接中…"),
                                tint = if (ready) colors.primary else colors.onSurfaceVariant)
                        }
                        IconButton({ client.showPanel(Panel.SEARCH) }) {
                            Icon(painterResource(R.drawable.ic_menu_search), context.ui("搜索"))
                        }
                    }, windowInsets = WindowInsets(0, 0, 0, 0))
                    val account = state.account
                    if (folders.size > 1) key(account) {
                        FolderStrip(folders, folder, motionEnabled, onSelect = { id ->
                            if (id == folder) scope.launch { list.scrollToItem(0) }
                            else client.selectFolder(id)
                        }, swipePosition = { swipePosition }, unread = { memory.unreadFolders[it] == true }, onMenu = { item, action ->
                            if (action == FolderAction.UNREAD) {
                                memory.unreadFolders[item.id] = memory.unreadFolders[item.id] != true
                                if (item.id != folder) client.selectFolder(item.id) else scope.launch { list.scrollToItem(0) }
                            } else onFolderMenu(item, action)
                        }, onMove = { from, to ->
                            val now = client.state.value
                            if (now.account == account && now.panel == Panel.CHATS && now.selected == null) {
                                val moved = folders.toMutableList().apply { add(to, removeAt(from)) }
                                onFolderOrder(now.account, folders, moved)
                            }
                        })
                    }
                }
                if (loading && (data.isNotEmpty() || hits.isNotEmpty()) && motionEnabled)
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                MiniAudio(client, (context.applicationContext as NeroApp).transfers.player, state.account)
            }
        }) { padding ->
        val swipeMode = context.getSharedPreferences("appearance", 0).getInt("chatSwipe", 0)
        val swipe = if (search || swipeMode != 0 || folders.size < 2) Modifier else Modifier.pointerInput(state.account, folders, folder, motionEnabled) {
            var distance = 0f
            val index = folders.indexOfFirst { it.id == folder }
            if (index < 0) return@pointerInput
            detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragCancel = { swipePosition = null }, onDragEnd = {
                val next = folders.getOrNull(index + if (distance < 0) 1 else -1)
                if (next != null && kotlin.math.abs(distance) >= minOf(72.dp.toPx(), size.width * 0.17f)) {
                    client.selectFolder(next.id)
                } else swipePosition = null
            }) { change, dx ->
                change.consume()
                distance += dx
                if (motionEnabled) swipePosition = folderSwipePosition(index, folders.size, distance, size.width)
            }
        }
        val page = remember(folder, list) { FolderPage(folder, list, data) }
        SideEffect { page.chats = data }
        AnimatedContent(page, modifier = Modifier.padding(padding).fillMaxSize().then(swipe), transitionSpec = {
            val forward = folders.indexOfFirst { it.id == targetState.id } > folders.indexOfFirst { it.id == initialState.id }
            val direction = if (forward) 1 else -1
            val duration = if (motionEnabled) 245 else 0
            slideInHorizontally(tween(duration)) { direction * it } togetherWith
                slideOutHorizontally(tween(duration)) { -direction * it }
        }) { current ->
            val chats = if (search) data else current.chats
            LazyColumn(Modifier.fillMaxSize(), state = current.scroll,
                contentPadding = PaddingValues(bottom = 12.dp)) {
                val split = if (search) state.personalResults.coerceIn(0, chats.size) else 0
                if (split > 0) items(chats.take(split), key = { it.id }) { chat ->
                    ChatListItem(chat, pictures, state.account, compact, state.previews, chat.isMuted(state.mutedScopes),
                        swipe = if (motionEnabled) Modifier.animateItem() else Modifier, onLongPress = { actions(chat) }, onOpen = { client.open(chat) })
                }
                if (search) items(state.sponsoredChats, key = { "ad:${it.uniqueId}" }) { ad ->
                    ListItem(headlineContent = { Text(context.ui("赞助") + " · " + (ad.chat?.title ?: context.ui("赞助聊天"))) },
                        supportingContent = { SponsorInfo(ad.sponsorInfo, ad.additionalInfo) },
                        modifier = Modifier.adVisibility { visible ->
                            if (visible && viewedAds.add(ad.uniqueId)) client.viewSponsoredChat(ad.uniqueId)
                        }.combinedClickable(onLongClick = { report(ad.uniqueId) },
                            onClick = { client.openSponsoredChat(ad.uniqueId, ad.chatId) }))
                }
                if (chats.isEmpty() && hits.isEmpty()) item {
                    val label = when {
                        search && state.query.isBlank() -> "输入名称、用户名或消息关键词"
                        search && loading -> "正在搜索…"
                        search -> "没有找到相关聊天或消息"
                        state.busy -> "正在获取会话…"
                        else -> "暂无消息，点右下角开始聊天"
                    }
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (loading) LoadingWheel()
                            Text(context.ui(label), color = colors.onSurfaceVariant)
                        }
                    }
                }
                items(if (split == 0) chats else chats.drop(split), key = { it.id }) { chat ->
                    ChatListItem(chat, pictures, state.account, compact, state.previews, chat.isMuted(state.mutedScopes),
                        swipe = (if (motionEnabled) Modifier.animateItem() else Modifier).then(
                            if (search || swipeMode != 1) Modifier else Modifier.pointerInput(chat.id, chat.pinned) {
                            var distance = 0f
                            detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                                if (distance < -80.dp.toPx()) client.pin(chat.id, !chat.pinned)
                            }) { change, dx -> change.consume(); distance += dx }
                        }), onLongPress = { actions(chat) }, onOpen = {
                            if (!search) chats.getOrNull(current.scroll.firstVisibleItemIndex)?.let {
                                memory.listAnchor = it.id to current.scroll.firstVisibleItemScrollOffset
                            }
                            client.open(chat)
                        })
                }
                if (hits.isNotEmpty()) item(key = "messageHeader") {
                    Text(context.ui("匹配的消息"), Modifier.padding(16.dp, 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = colors.primary)
                }
                items(hits, key = { "message:${it.chat.id}:${it.message.id}" }) { hit ->
                    val preview = context.resultPreview(hit.message, false)
                    ListItem(
                        headlineContent = { Text(hit.chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Column {
                                Text(preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(context.resultMeta(hit.message, false, preview), style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().clickable {
                            client.openForward(hit.chat.id, hit.message.id, 0L)
                        })
                }
                if (search && state.messageOffset.isNotEmpty()) item(key = "moreMessages") {
                    TextButton(client::moreSearchMessages, Modifier.fillMaxWidth(), enabled = !state.searchingMessages) {
                        Text(context.ui(if (state.searchingMessages) "正在搜索…" else "加载更多"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun LoadingWheel() {
    if (LocalContext.current.motionEnabled()) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
}

private class FolderPage(val id: Int, val scroll: LazyListState, initial: List<Chat>) {
    var chats by mutableStateOf(initial)
}

@Composable
private fun ChatSearchField(client: Client, initial: String) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var term by remember { mutableStateOf(initial) }
    LaunchedEffect(Unit) { if (initial.isBlank()) focus.requestFocus() }
    LaunchedEffect(term) {
        if (term.isNotBlank()) delay(300)
        if (client.state.value.query != term) client.search(term)
    }
    Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(client::back) { Icon(painterResource(R.drawable.ic_menu_revert), context.ui("返回")) }
        OutlinedTextField(term, { term = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
            shape = CircleShape, placeholder = { Text(context.ui("搜索聊天和消息")) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }))
    }
}

@Composable
internal fun ChatListItem(chat: Chat, pictures: Pictures, account: Int, compact: Boolean, previews: Boolean,
                         muted: Boolean, swipe: Modifier, onLongPress: () -> Unit, saved: Boolean = false, onOpen: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val unread = chat.unread > 0 || chat.markedUnread
    val name = chat.title.ifBlank { context.ui("未命名会话") }
    val kind = when (chat.kind) { ChatKind.GROUP -> context.ui("群组"); ChatKind.CHANNEL -> context.ui("频道"); else -> "" }
    val preview = if (previews) chat.preview.ifBlank { context.ui("暂无消息") } else ""
    val detail = listOf(kind, preview).filter(String::isNotBlank).joinToString(" · ")
    Row(Modifier.fillMaxWidth().then(swipe).combinedClickable(onClick = onOpen, onLongClick = onLongPress)
        .padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (saved) Box(Modifier.size(54.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_menu_save), null, Modifier.size(26.dp), tint = colors.onPrimary)
        } else Picture(pictures, account, chat.avatar?.small ?: 0, 256, Modifier.size(if (compact) 44.dp else 54.dp)
            .clip(CircleShape).background(colors.secondaryContainer), alternate = chat.avatar?.big ?: 0) {
            Text(contactInitial(name), style = MaterialTheme.typography.titleLarge, color = colors.onSecondaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (chat.kind == ChatKind.SECRET) "🔒 $name" else name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium, fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal)
            if (detail.isNotBlank()) Text(detail, maxLines = if (context.getSharedPreferences("appearance", 0).getBoolean("threeLines", false)) 2 else 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val time = chat.lastDate * 1000L
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val receipt = chat.receipt()
                if (receipt.isNotEmpty()) Text(receipt, color = colors.primary, style = MaterialTheme.typography.labelLarge,
                    letterSpacing = (-3).sp, modifier = Modifier.clearAndSetSemantics {
                        contentDescription = context.ui(if (receipt.length == 2) "已读" else "未读")
                    })
                if (time > 0) Text(DateFormat.format(if (DateUtils.isToday(time)) "HH:mm" else "MM/dd", time).toString(),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            if (unread) {
                val description = if (chat.unread > 0) context.ui("%d 条未读消息").format(chat.unread) else context.ui("标记为未读")
                val badge = Modifier.clearAndSetSemantics { contentDescription = description }
                val tint = if (muted) colors.surfaceVariant else colors.primary
                Box(badge.defaultMinSize(22.dp, 22.dp).background(tint, CircleShape).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center) {
                    if (chat.unread > 0) Text(unreadLabel(chat.unread), color = if (muted) colors.onSurfaceVariant else colors.onPrimary,
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            } else if (chat.pinned) Icon(painterResource(R.drawable.ic_chat_pin), context.ui("已置顶"), Modifier.size(16.dp))
        }
    }
}
