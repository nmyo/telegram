package org.nerogram.client

import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.semantics.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Date

private val shade = Color(0x77000000)
private val videoBackground = Color(0xff29323b)

// Some service strings are not yet in the shared dictionary.
private fun Context.service(zh: String, en: String) = ui(zh).let {
    if (it == zh && ui("打开") == "Open") en else it
}

private class BubbleScope(
    val activity: MainActivity, val client: Client, val pictures: Pictures, val id: Long,
    val timestamps: Boolean, val highlight: Long, val onMention: (Message) -> Unit,
    val menu: (Message) -> Unit, val select: (Message) -> Unit, val link: (MessageLink) -> Unit,
    val radius: Dp, val style: TextStyle, val thumbnails: Boolean,
    val account: Int, val kind: ChatKind, val chat: Chat, val selection: Set<Long>, val toggle: (List<Long>) -> Unit
) {
    fun thumbnail(a: Attachment) = if (a.spoiler || !thumbnails) 0 else a.previewId

    fun stamp(messages: List<Message>): String = listOf(
        if (messages.any { it.edited }) activity.ui("已编辑") else "",
        if (timestamps) DateFormat.format("HH:mm", Date(messages.last().date * 1000L)).toString() else "",
        messages.map { it.status }.filter { it.isNotBlank() }.distinct().joinToString(" ").ifEmpty {
            chat.receipt(messages.maxOf { it.id }, messages.all { it.alignAsSent })
        }
    ).filter { it.isNotBlank() }.joinToString("  ")

    fun open(m: Message, album: Boolean = false) {
        val a = m.attachment ?: return
        if (!m.shareable || m.selfDestruct) return activity.protectedMedia(id, m)
        when {
            album -> viewMedia(activity, client, id, m)
            a.kind == MediaKind.PHOTO -> viewPhoto(activity, client, id, m)
            a.kind == MediaKind.DOCUMENT || a.kind == MediaKind.STICKER -> {
                if (a.path.isNotBlank()) openAttachment(activity, a, id, m.id)
                else if (!a.downloading) client.download(a.fileId)
            }
            else -> playMedia(activity, client, id, m)
        }
    }
}

@Composable
internal fun MessageBubble(
    client: Client, pictures: Pictures, id: Long, group: List<Message>, timestamps: Boolean, chat: Chat,
    highlight: Long, onTag: (String) -> Unit, onMention: (Message) -> Unit,
    selection: Set<Long>, toggle: (List<Long>) -> Unit, onMenu: (Message) -> Unit, onButton: (Message, MessageButton) -> Unit, onCommand: (String) -> Unit
) {
    val first = group.firstOrNull() ?: return
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<MainActivity>().first()
    }
    val prefs = remember(context) { context.getSharedPreferences("appearance", Context.MODE_PRIVATE) }
    val radius = when (prefs.getInt("radius", 0)) { 1 -> 6.dp; 2 -> 24.dp; else -> 17.dp }
    val size = 14 + prefs.getInt("size", 0).coerceIn(0, 4) * 2
    val colors = MaterialTheme.colorScheme
    val kind = chat.kind
    val alignEnd = group.all { it.alignAsSent }
    val ids = group.map { it.id }
    val choosing = selection.isNotEmpty()
    val checked = ids.all { it in selection }
    val active = ids.any { it in selection }
    val scope = BubbleScope(activity, client, pictures, id, timestamps, highlight, onMention, onMenu,
        { if (ids.all { key -> key > 0 }) toggle(ids) else onMenu(it) }, { link ->
            when {
                link.isCommand -> onCommand(link.url)
                link.isTag -> onTag(link.url)
                else -> client.openMention(id, link)
            }
        }, radius, MaterialTheme.typography.bodyLarge.copy(fontSize = size.sp, lineHeight = (size + 5).sp,
            color = if (alignEnd) colors.onSecondaryContainer else colors.onSurface),
        context.loadThumbnails(), client.state.value.account, kind, chat, selection, toggle)
    val clear = group.size == 1 && first.bubbleContent().isBareAttachment() &&
        (first.attachment?.kind == MediaKind.STICKER || first.attachment?.roundVideo == true)
    val background = when {
        clear -> Color.Transparent
        alignEnd -> {
            val backdrop = prefs.getInt("backdrop", 0)
            remember(colors, backdrop) { colors.sentBubble(backdrop) }
        }
        else -> colors.surface
    }
    val width = LocalConfiguration.current.screenWidthDp - 60
    Row(Modifier.fillMaxWidth().background(actionColor(if (active) colors.primary.copy(alpha = .14f) else Color.Transparent)),
        verticalAlignment = Alignment.Bottom) {
    val duration = if (context.motionEnabled()) 145 else 0
    androidx.compose.animation.AnimatedVisibility(visible = choosing,
        enter = androidx.compose.animation.expandHorizontally(tween(duration), Alignment.Start),
        exit = androidx.compose.animation.shrinkHorizontally(tween(duration), Alignment.Start)) {
        val label = context.ui(if (ids.size > 1) "选择相册" else "选择消息")
        Box(Modifier.width(36.dp).height(46.dp).clickable(enabled = choosing, role = Role.Checkbox) { toggle(ids) }
            .semantics { contentDescription = label; selected = checked }, contentAlignment = Alignment.Center) { SelectionMark(checked) }
    }
    Box(Modifier.weight(1f)) {
    Column(Modifier.fillMaxWidth().padding(start = if (alignEnd && !choosing) 42.dp else 0.dp,
        end = if (alignEnd) 0.dp else 42.dp, top = 4.dp),
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        val card = if (group.size > 1) Modifier.width(width.coerceIn(120, 320).dp) else Modifier
        Column(card.background(background, RoundedCornerShape(radius))) {
            with(scope) {
                if (group.isVisualAlbum()) Album(group)
                else group.forEachIndexed { index, message ->
                    key(message.id) {
                        Box {
                            Part(message, index > 0, index < group.lastIndex)
                            if (choosing && group.size > 1) {
                                val selectedItem = message.id in selection
                                Box(Modifier.matchParentSize().clickable(role = Role.Checkbox) { toggle(listOf(message.id)) }
                                    .semantics { selected = selectedItem; contentDescription = activity.ui("选择附件") },
                                    contentAlignment = Alignment.CenterEnd) {
                                    SelectionMark(selectedItem, Modifier.padding(end = 8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!choosing) for (message in group) for (buttons in message.buttons) {
            if (buttons.isEmpty()) continue
            Row(Modifier.width(width.coerceIn(140, 300).dp).padding(top = 4.dp)) {
                for (button in buttons) {
                    Button(onClick = { onButton(message, button) },
                        modifier = Modifier.weight(1f).padding(horizontal = 2.dp).height(40.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp), shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary)) {
                        Text(button.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (choosing && group.size == 1) Box(Modifier.matchParentSize().clickable { toggle(ids) })
    }
    }
}

@Composable
private fun BubbleScope.flash(active: Boolean): Modifier {
    if (!active || highlight == 0L) return Modifier
    val alpha = remember(highlight) { Animatable(1f) }
    val motion = LocalContext.current.motionEnabled()
    LaunchedEffect(alpha, motion) {
        if (motion) alpha.animateTo(0f, tween(1500, delayMillis = 450))
        else { kotlinx.coroutines.delay(450); alpha.snapTo(0f) }
    }
    val color = if (MaterialTheme.colorScheme.surface.luminance() < .5f) Color(0x66ffd54f) else Color(0x552f95d0)
    return Modifier.drawWithContent {
        drawContent()
        drawRoundRect(color, cornerRadius = CornerRadius(radius.toPx()), alpha = alpha.value)
    }
}

@Composable
private fun BubbleScope.Header(m: Message, joined: Boolean, album: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val pad = if (album) Modifier.padding(horizontal = 8.dp, vertical = 3.dp) else Modifier
    val heading = m.senderHeading(chat)
    if (!joined && heading.isNotBlank()) {
        val mention = m.senderUsername.isNotBlank() && kind == ChatKind.GROUP
        Text(heading, if (mention) pad.clickable { onMention(m) } else pad,
            color = colors.primary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, fontSize = 13.sp)
    }
    if (m.forwardFrom.isNotBlank()) {
        val origin = m.forwardChatId != 0L || m.forwardUserId != 0L
        val modifier = if (album) Modifier.padding(horizontal = 8.dp) else Modifier
        Text(activity.service("转发自 ", "Forwarded from ") + m.forwardFrom,
            if (origin) modifier.clickable { client.openForward(m.forwardChatId, m.forwardMessageId, m.forwardUserId) } else modifier,
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (!joined && m.replyId != 0L) Text(activity.ui("回复消息 #%d").format(m.replyId), pad,
        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, fontSize = 13.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Stamp(value: String, overlay: Boolean, modifier: Modifier = Modifier) {
    if (value.isBlank()) return
    val bg = if (overlay) modifier.background(shade, RoundedCornerShape(10.dp)) else modifier
    Text(value, bg.padding(horizontal = 6.dp, vertical = 1.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (overlay) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall, fontSize = 11.sp)
}

// Measure the actual styled caption and timestamp; don't guess widths from character counts.
@Composable
private fun Stamped(value: String, caption: Boolean, full: Boolean, multiline: Boolean = false,
                    content: @Composable () -> Unit) {
    if (value.isBlank()) { content(); return }
    Layout(content = { Box { content() }; Stamp(value, false) }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val stamp = children[1].measure(loose)
        val reserve = stamp.width + 4.dp.roundToPx()
        val inline = !multiline && reserve < loose.maxWidth && if (caption)
            children[0].maxIntrinsicWidth(Constraints.Infinity) <= loose.maxWidth - reserve
        else loose.maxWidth - reserve >= 36.dp.roundToPx()
        val body = children[0].measure(loose.copy(maxWidth = loose.maxWidth - if (inline) reserve else 0))
        val width = if (full) loose.maxWidth else constraints.constrainWidth(
            if (inline) body.width + reserve else maxOf(body.width, stamp.width))
        val height = if (inline) maxOf(body.height, stamp.height) else body.height + stamp.height
        layout(width, height) {
            body.placeRelative(0, 0)
            stamp.placeRelative(width - stamp.width, height - stamp.height)
        }
    }
}

@Composable
private fun BubbleScope.Album(group: List<Message>) {
    val captions = group.map { it to it.bubbleContent() }.filter { it.second.text.isNotBlank() }
    val (above, below) = captions.partition { it.first.captionAbove }
    val status = stamp(group)
    Column(flash(group.any { it.id == highlight }).fillMaxWidth().padding(3.dp)) {
        val ids = group.map { it.id }
        val selecting = selection.isNotEmpty()
        @Composable fun groupTarget(target: List<Long> = ids, content: @Composable () -> Unit) {
            Box {
                content()
                if (selecting) Box(Modifier.matchParentSize().combinedClickable(
                    onLongClick = { toggle(target) }, onClick = { toggle(target) }))
            }
        }
        groupTarget { Column {
            Header(group.first(), false, album = true)
            above.forEach { (m, content) -> AlbumCaption(m, content, "") }
        } }
        Box {
            Layout(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(maxOf(3.dp, radius - 3.dp)))
                .background(MaterialTheme.colorScheme.outlineVariant), content = {
                group.forEach { m -> key(m.id) {
                    Box(Modifier.fillMaxSize()) {
                        groupTarget(listOf(m.id)) { Preview(m, Modifier.fillMaxSize(), album = true) }
                        if (selecting) Box(Modifier.align(Alignment.TopEnd).size(40.dp)
                            .clickable(role = Role.Checkbox) { toggle(listOf(m.id)) }
                            .semantics { selected = m.id in selection; contentDescription = activity.ui("选择附件") },
                            contentAlignment = Alignment.Center) {
                            SelectionMark(m.id in selection)
                        }
                    }
                } }
            }) { children, constraints ->
                val tiles = albumTiles(group.map { it.attachment!! }, constraints.maxWidth, 2.dp.roundToPx())
                val cells = children.mapIndexed { i, child ->
                    val tile = tiles[i]
                    child.measure(Constraints.fixed(tile.width.coerceAtLeast(0), tile.height.coerceAtLeast(0)))
                }
                layout(constraints.maxWidth, tiles.maxOf { it.y + it.height }) {
                    cells.forEachIndexed { i, cell -> cell.place(tiles[i].x, tiles[i].y) }
                }
            }
            if (below.isEmpty()) Stamp(status, true, Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 4.dp))
        }
        groupTarget { Column {
            below.forEachIndexed { i, (m, content) -> AlbumCaption(m, content, if (i == below.lastIndex) status else "") }
        } }
    }
}

@Composable
private fun BubbleScope.AlbumCaption(m: Message, content: Message, status: String) {
    Box(Modifier.fillMaxWidth().combinedClickable(onLongClick = { select(m) }, onClick = { menu(m) }).padding(8.dp, 4.dp)) {
        Stamped(status, caption = true, full = true, multiline = '\n' in content.text) {
            MessageText(content, style, mention = link)
        }
    }
}

@Composable
private fun BubbleScope.Picture(file: Int, edge: Int, photo: Boolean, modifier: Modifier) {
    key(account, file, edge, pictures) {
        val image by produceState<android.graphics.Bitmap?>(null) { value = pictures.load(file, edge) }
        val bitmap = image
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
        else if (photo) Image(painterResource(R.drawable.ic_menu_gallery), null, modifier, contentScale = ContentScale.Inside)
        else Spacer(modifier)
    }
}

private fun Attachment.percent() = "${(100.0 * downloaded / bytes).toInt().coerceIn(0, 100)}%"
private fun Attachment.time() = if (duration > 0) "%d:%02d".format(duration / 60, duration % 60) else ""
private fun Attachment.detail(context: Context): String {
    val progress = when {
        path.isNotBlank() || !downloading -> ""
        bytes > 0 -> percent()
        else -> context.ui("下载中…")
    }
    val size = if (bytes > 0) Formatter.formatFileSize(context, bytes) else ""
    return listOf(time(), size, progress).filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
private fun BubbleScope.Preview(m: Message, modifier: Modifier, album: Boolean = false, status: String = "") {
    val a = m.attachment!!
    val video = a.kind == MediaKind.VIDEO
    val photo = a.kind == MediaKind.PHOTO
    val badge = when {
        album && a.downloading && a.bytes > 0 -> a.percent()
        album && video -> a.time()
        video -> a.detail(activity)
        else -> ""
    }
    val shape = when {
        album -> RoundedCornerShape(0.dp)
        a.roundVideo -> CircleShape
        else -> RoundedCornerShape(maxOf(6.dp, radius - 3.dp))
    }
    val background = when {
        album || video -> videoBackground
        a.kind == MediaKind.STICKER && m.bubbleContent().isBareAttachment() -> Color.Transparent
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Box(modifier.combinedClickable(onLongClick = { select(m) },
        onClickLabel = when { video -> activity.ui("播放"); photo -> activity.ui("图片"); else -> null },
        onClick = { open(m, album) })) {
        Box(Modifier.matchParentSize().clip(shape).background(background)) {
            Picture(thumbnail(a), 640, photo, Modifier.fillMaxSize())
        }
        if (video) Icon(painterResource(R.drawable.ic_media_play), activity.ui("播放"),
            Modifier.align(Alignment.Center).size(if (album) 30.dp else 48.dp).background(shade, CircleShape)
                .padding(if (album) 7.dp else 12.dp), tint = Color.White)
        if (badge.isNotBlank()) Text(badge, Modifier.padding(if (album) 4.dp else 6.dp)
            .background(shade, RoundedCornerShape(10.dp)).padding(5.dp, 1.dp), color = Color.White,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Stamp(status, true, Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 3.dp))
    }
}

@Composable
private fun BubbleScope.content(m: Message): Message {
    val base = if (m.pinTargetId == 0L) m.bubbleContent() else {
        val state by client.state.collectAsStateWithLifecycle()
        val target = state.messages.firstOrNull { it.id == m.pinTargetId }?.bubbleContent()
        val summary = target?.text?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
            ?: target?.attachment?.let { it.name.ifBlank { activity.service("消息", "Message") } }
        val actor = m.sender.ifBlank { activity.service("有人", "Someone") }
        m.copy(text = actor + " " + activity.service("置顶了消息", "pinned a message") +
            if (summary.isNullOrBlank()) "" else "\n$summary", links = emptyList(), styles = emptyList(), attachment = null)
    }
    if (!m.selfDestruct) return base
    val label = when {
        m.selfDestructImmediately -> activity.service("阅后即焚 · 打开后销毁", "Self-destruct · Destroy after opening")
        m.selfDestructTime > 0 -> activity.service("阅后即焚 · %d 秒后销毁", "Self-destruct · Destroy after %d s").format(m.selfDestructTime)
        else -> activity.service("阅后即焚", "Self-destruct")
    }
    return base.copy(text = listOf(base.text, label).filter { it.isNotBlank() }.joinToString("\n"))
}

@Composable
private fun BubbleScope.Part(m: Message, joinedTop: Boolean, joinedBottom: Boolean) {
    val content = content(m).let { if (m.poll == null) it else it.copy(text = it.text.substringBefore("\n• ")) }
    val a = content.attachment
    val joined = joinedTop || joinedBottom
    val compact = content.isBareAttachment() && (a?.visual() == true || a?.kind == MediaKind.STICKER)
    val inset = if (compact) 3 else 11
    val vertical = if (compact) 3.dp else 7.dp
    val config = LocalConfiguration.current
    val side = minOf(config.screenWidthDp, config.screenHeightDp).coerceAtLeast(160)
    val available = (config.screenWidthDp - 60 - 2 * inset).coerceAtLeast(90)
    val video = a?.kind == MediaKind.VIDEO
    val size = if (a != null && video) a.videoSize(side, config.smallestScreenWidthDp >= 600) else 234 to 176
    val width = minOf(size.first, available, if (joined) 320 - 2 * inset else Int.MAX_VALUE)
    val visual = a != null && (video || a.kind == MediaKind.PHOTO || (a.kind == MediaKind.STICKER && thumbnail(a) > 0))
    val info = a != null && !video && a.kind != MediaKind.PHOTO
    val above = m.captionAbove && visual
    val textEnd = !above && content.text.isNotBlank()
    val status = if (joinedBottom) "" else stamp(listOf(m))
    val overlay = visual && !textEnd && !info
    val card = if (joined) Modifier.fillMaxWidth() else Modifier
    val body = if (video && !joined) Modifier.widthIn(max = size.first.dp) else Modifier
    Column(card.then(flash(highlight == m.id)).combinedClickable(onLongClick = { select(m) }, onClick = { menu(m) })
        .padding(start = inset.dp, end = inset.dp, top = if (joinedTop) 1.dp else vertical,
            bottom = if (joinedBottom) 1.dp else vertical)) {
        Header(m, joinedTop)
        m.poll?.let { poll -> PollOptions(poll) { client.vote(id, m.id, poll, it) } }
        if (above && content.text.isNotBlank()) MessageText(content, style, body.padding(bottom = 4.dp), link)
        if (visual) Preview(m, Modifier.align(Alignment.CenterHorizontally).width(width.dp)
            .aspectRatio(size.first.toFloat() / size.second), status = if (overlay) status else "")
        if (info && a != null) {
            val infoWidth = when {
                joined -> Modifier.fillMaxWidth()
                a.kind == MediaKind.DOCUMENT -> Modifier.width(minOf(320, available).dp)
                a.kind == MediaKind.STICKER -> Modifier
                else -> Modifier.width(minOf(262, side - 80).dp)
            }
            AttachmentInfo(m, a, infoWidth, if (textEnd) "" else status)
        }
        if (textEnd) {
            val pin = if (m.pinTargetId != 0L) Modifier.combinedClickable(onLongClick = { select(m) },
                onClick = { client.jumpToMessage(id, m.pinTargetId) }) else Modifier
            val caption = if (a == null) Modifier else Modifier.padding(top = 4.dp)
                .widthIn(max = (if (visual) width else available).dp)
            Box(body.then(caption).then(pin)) {
                Stamped(status, caption = a != null, full = joined || visual, multiline = a != null && '\n' in content.text) {
                    MessageText(content, style, mention = link)
                }
            }
        } else if (!overlay && !info) Stamp(status, false, Modifier.align(Alignment.End))
    }
}

@Composable
private fun BubbleScope.AttachmentInfo(m: Message, a: Attachment, modifier: Modifier, status: String) {
    val colors = MaterialTheme.colorScheme
    val doc = a.kind == MediaKind.DOCUMENT
    val audio = a.kind == MediaKind.AUDIO || a.kind == MediaKind.VOICE
    val thumb = thumbnail(a)
    val detail = a.detail(activity)
    val action = when { a.path.isNotBlank() -> "↗"; a.downloading -> "…"; else -> "↓" }
    val title = a.name.ifBlank { activity.ui(when (a.kind) {
        MediaKind.AUDIO -> "音频"
        MediaKind.VOICE -> "语音"
        else -> "附件"
    }) }
    if (audio && a.fileId > 0) {
        val playback = (activity.application as NeroApp).transfers.player
        val key = PlaybackKey(account, id, m.id, a.fileId)
        val current = playback.key == key
        val playing = current && playback.playing
        val player = playback.engine.takeIf { current }
        Column(modifier.combinedClickable(onLongClick = { select(m) }, onClick = { open(m) })) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AudioButton(playing) { open(m) }
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(title, color = style.color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (player == null) Text(detail, color = colors.onSurfaceVariant, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (status.isNotBlank()) Text(status, Modifier.align(Alignment.End), color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall)
                }
                if (playing && selection.isEmpty()) IconButton({ menu(m) }) {
                    Icon(painterResource(R.drawable.ic_chat_menu), activity.ui("更多"))
                }
            }
            if (player != null) key(key) { Timeline(player, true, compact = true) {} }
        }
        return
    }
    Column(modifier.combinedClickable(onLongClick = { select(m) }, onClick = { open(m) })) {
        val height = when {
            doc -> 58.dp
            a.kind == MediaKind.VOICE -> 56.dp
            audio -> 68.dp
            else -> 0.dp
        }
        Row(Modifier.heightIn(min = height), verticalAlignment = Alignment.CenterVertically) {
            if (doc && thumb > 0) Picture(thumb, 160, false, Modifier.size(52.dp).clip(MaterialTheme.shapes.small))
            else if (doc || audio) Box(Modifier.size(44.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                if (doc) Text(action, color = colors.onPrimary, fontSize = 17.sp)
                else Icon(painterResource(if (a.kind == MediaKind.AUDIO) R.drawable.ic_audio else R.drawable.ic_media_play),
                    title, Modifier.size(26.dp), tint = colors.onPrimary)
            }
            val pad = if (doc || audio) Modifier.weight(1f).padding(horizontal = 9.dp) else Modifier
            Column(pad) {
                if (doc) {
                    Text(title, color = style.color, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(detail.ifBlank { activity.ui("文件") }, style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Stamped(status, caption = doc, full = doc || audio) {
                    if (doc) Text(activity.ui(when {
                        a.path.isNotBlank() -> "使用其它应用打开..."
                        a.downloading -> "下载中…"
                        else -> "下载"
                    }), color = if (a.path.isNotBlank()) colors.primary else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else Text((if (audio) "" else "$action  ") + title + if (detail.isBlank()) "" else "\n$detail",
                        color = colors.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                        maxLines = if (audio) 2 else 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
