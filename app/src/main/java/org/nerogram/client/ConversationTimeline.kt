package org.nerogram.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
internal fun ConversationTimeline(client: Client, pictures: Pictures, id: Long, readable: () -> Boolean,
    visible: (Set<Long>) -> Unit, report: (SponsoredMessage) -> Unit,
    bubble: @Composable (List<Message>, Boolean, Long) -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val chat = state.selected?.takeIf { it.id == id } ?: return
    val ctx = LocalContext.current
    val animateRows = ctx.motionEnabled() && chat.kind != ChatKind.SECRET
    val focused = LocalWindowInfo.current.isWindowFocused
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val rows = remember(state.messages, state.unreadAnchor, state.unreadCount, state.sponsoredMessages,
        state.sponsoredMessagesBetween, state.sponsoredAtLatest, chat.kind) { state.timelineRows().asReversed() }
    val prefetched = remember(state.conversationId) { mutableSetOf<Int>() }
    val viewed = remember(state.conversationId) { mutableSetOf<Long>() }
    var lastSent by remember(state.conversationId) { mutableLongStateOf(state.sentCount) }
    LaunchedEffect(state.sentCount) {
        if (state.sentCount > lastSent && rows.isNotEmpty()) list.scrollToItem(0)
        lastSent = state.sentCount
    }
    var highlighted by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.jumpTarget, rows) {
        val target = state.jumpTarget
        if (target != 0L) {
            val index = rows.indexOfFirst { group -> group.any { it.id == target } }
            if (index >= 0) {
                if (ctx.motionEnabled() && kotlin.math.abs(list.firstVisibleItemIndex - index) < 32)
                    list.animateScrollToItem(index) else list.scrollToItem(index)
                highlighted = target
                client.clearJumpTarget()
            }
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != 0L) { kotlinx.coroutines.delay(2000); highlighted = 0L }
    }
    // Match layout keys rather than positions: the previous frame may still be on screen.
    val canRead = focused && readable()
    LaunchedEffect(rows, canRead, state.conversationId) {
        val byKey = rows.associateBy { it.first().id }
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.key } }.collect { keys ->
            val messages = keys.flatMap { byKey[it as? Long].orEmpty() }
            visible(messages.mapTo(mutableSetOf()) { it.id })
            if (canRead && readable()) {
                val ids = messages.filter { it.id > 0 && it.status.isEmpty() }.map { it.id }
                if (ids.isNotEmpty()) client.viewed(state.account, state.conversationId, id, ids)
                if (chat.kind != ChatKind.SECRET) {
                    val policy = ctx.autoMedia(state.account)
                    for (message in messages) {
                        val media = message.attachment ?: continue
                        if (!message.shareable || message.selfDestruct || message.outgoing || !policy.accepts(media)) continue
                        if (prefetched.add(media.fileId)) scope.launch {
                            if (ctx.autoMedia(state.account).accepts(media)) client.resolve(state.account, media.fileId, 2)
                        }
                    }
                }
            }
        }
    }
    val sponsor: @Composable (SponsoredMessage) -> Unit = { ad ->
        key(ad.id) { Sponsor(client, pictures, id, ad, report, canRead) {
            if (canRead && readable() && viewed.add(ad.id)) client.viewSponsored(id, ad.id)
        } }
    }
    val nearStart by remember { derivedStateOf {
        val info = list.layoutInfo
        info.visibleItemsInfo.lastOrNull()?.let { it.index >= info.totalItemsCount - 5 } == true
    } }
    LaunchedEffect(nearStart, rows.size, state.loadingHistory, state.hasOlder, state.error) {
        if (nearStart && state.hasOlder && !state.loadingHistory && state.error == null) client.loadOlder()
    }
    Column(Modifier.fillMaxSize().background(chatBackdrop(ctx.getSharedPreferences("appearance", 0).getInt("backdrop", 0)))) {
        if (chat.kind == ChatKind.PRIVATE && state.messages.size >= 2) {
            state.sponsoredMessages.firstOrNull { it.id != 0L }?.let { ad ->
                key(ad.id) { sponsor(ad) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (rows.isEmpty()) Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.loadingHistory) LoadingWheel()
                Text(ctx.ui(if (state.loadingHistory) "正在读取消息…" else "打个招呼吧  ฅ^•ﻌ•^ฅ"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true,
                contentPadding = PaddingValues(8.dp, 6.dp)) {
                items(rows, key = { it.first().id }) { group ->
                    val first = group.first()
                    val ad = first.sponsored
                    when {
                        first.unreadDivider -> Row(Modifier.fillMaxWidth().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f))
                            Text(ctx.ui("未读消息"), Modifier.padding(horizontal = 10.dp), color = MaterialTheme.colorScheme.primary)
                            HorizontalDivider(Modifier.weight(1f))
                        }
                        first.pinTargetId != 0L -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton({ client.jumpToMessage(id, first.pinTargetId) }) { Text(pinText(state, first, ctx)) }
                        }
                        ad != null -> sponsor(ad)
                        else -> {
                            // Never keep a fading copy of protected or expiring content.
                            val motion = if (animateRows && group.all { it.shareable && !it.selfDestruct })
                                Modifier.animateItem(fadeOutSpec = null) else Modifier
                            Box(motion) {
                                bubble(group, state.timestamps, highlighted.takeIf { h -> group.any { it.id == h } } ?: 0L)
                            }
                        }
                    }
                }
            }
            if (rows.isNotEmpty() && state.loadingHistory && ctx.motionEnabled())
                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).height(2.dp))
            if (list.isScrollInProgress) {
                val index = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                val date = index?.let { rows.getOrNull(it)?.first()?.date } ?: 0
                if (date > 0) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), shape = CircleShape) {
                    Text(android.text.format.DateFormat.format("yyyy/MM/dd", date * 1000L).toString(),
                        Modifier.padding(12.dp, 5.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
            val jumpSource = pressSource()
            if (list.canScrollBackward) FloatingActionButton({ scope.launch {
                if (ctx.motionEnabled() && list.firstVisibleItemIndex < 32) list.animateScrollToItem(0) else list.scrollToItem(0)
            } }, Modifier.align(Alignment.BottomEnd).padding(12.dp).pageEntrance(Unit, popup = true)
                .pressMotion(jumpSource), interactionSource = jumpSource) {
                Icon(painterResource(R.drawable.ic_arrow_down), ctx.ui("回到最新消息"))
            }
        }
    }
}

private fun pinText(state: Screen, message: Message, ctx: android.content.Context): String {
    val actor = message.sender.takeIf { it.isNotBlank() } ?: ctx.ui("有人")
    val target = state.messages.firstOrNull { it.id == message.pinTargetId }
    val kind = target?.attachment?.kind
    val english = ctx.ui("设置") == "Settings"
    val label = when (kind) {
        MediaKind.VIDEO -> if (english) "a video" else "一段视频"
        MediaKind.PHOTO -> if (english) "a photo" else "一张照片"
        MediaKind.AUDIO -> if (english) "an audio" else "一段音频"
        MediaKind.VOICE -> if (english) "a voice message" else "一条语音"
        MediaKind.DOCUMENT -> if (english) "a file" else "一个文件"
        MediaKind.STICKER -> if (english) "a sticker" else "一个贴纸"
        else -> if (english) "a message" else "一条消息"
    }
    return if (english) "$actor pinned $label" else "$actor 置顶了$label"
}
