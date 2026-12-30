package org.nerogram.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nerogram.client.ui.contacts.contactInitial

@Composable
private fun Identity(pictures: Pictures, account: Int, portrait: Portrait?, name: String, subtitle: String) {
    val colors = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Picture(pictures, account, portrait?.small ?: 0, 320, Modifier.size(104.dp).clip(CircleShape)
            .background(colors.secondaryContainer).clickable(enabled = portrait != null) { expanded = true }, alternate = portrait?.big ?: 0) {
            Text(contactInitial(name), style = MaterialTheme.typography.headlineLarge, color = colors.onSecondaryContainer)
        }
        Text(name, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) Text(subtitle, color = colors.onSurfaceVariant)
    }
    if (expanded && portrait != null) Dialog({ expanded = false }) {
        Picture(pictures, account, portrait.big, AVATAR_EDGE,
            Modifier.fillMaxWidth().aspectRatio(1f).clickable { expanded = false }, false) {
            Text(LocalContext.current.ui("返回"))
        }
    }
}

@Composable
private fun ActionRow(text: String, icon: Int, enabled: Boolean = true, click: () -> Unit) {
    val context = LocalContext.current
    ListItem(headlineContent = { Text(context.ui(text)) }, leadingContent = { Icon(painterResource(icon), null) },
        modifier = Modifier.clickable(enabled = enabled, onClick = click))
}

@Composable
internal fun OwnProfile(client: Client, pictures: Pictures, phone: String, edit: (Boolean) -> Unit,
                        username: () -> Unit, accountSettings: () -> Unit, photo: () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val me = state.profile
    val enabled = me != null && !state.searching && !state.savingProfile
    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
        if (me == null) {
            if (state.searching) Box { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else Box(contentAlignment = Alignment.Center) {
                Button({ client.showPanel(Panel.PROFILE) }) { Text(context.ui("重试")) }
            }
            return@Surface
        }
        val handle = me.username.removePrefix("@")
        val scope = rememberCoroutineScope()
        var menu by remember(state.account) { mutableStateOf(false) }
        var qr by remember(state.account, handle) { mutableStateOf(false) }
        val url = "https://t.me/$handle"
        fun share() {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
            }, context.ui("分享")))
        }
        if (qr) ProfileQr(url, { qr = false }, ::share)
        key(state.account, me.id) {
            ProfileStories(client, pictures, state.account) {
                Box(Modifier.fillMaxWidth()) {
                    Identity(pictures, state.account, me.avatar ?: state.ownAvatar, me.name,
                        if (handle.isEmpty()) "" else "@$handle")
                    if (handle.isNotEmpty()) FilledTonalIconButton({ qr = true }, Modifier.align(Alignment.TopStart)) {
                        Icon(painterResource(R.drawable.ic_profile_qr), context.ui("二维码"))
                    }
                    Box(Modifier.align(Alignment.TopEnd)) {
                        FilledTonalIconButton({ menu = !menu }) {
                            Icon(painterResource(R.drawable.ic_chat_menu), context.ui("更多"))
                        }
                    }
                }
                if (menu) {
                    androidx.activity.compose.BackHandler { menu = false }
                    Row(Modifier.fillMaxWidth().pageEntrance(Unit, popup = true).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (handle.isNotEmpty()) FilledTonalButton({ menu = false; share() }) { Text(context.ui("分享")) }
                        val avatar = me.avatar ?: state.ownAvatar
                        if (avatar != null) FilledTonalButton({
                                menu = false
                                scope.launch {
                                    try {
                                        val file = avatar.big.takeIf { it > 0 } ?: avatar.small
                                        val path = requireNotNull(client.resolve(state.account, file, 6))
                                        if (client.state.value.account != state.account) return@launch
                                        val uri = MediaProvider.grant(context, Attachment(file, MediaKind.PHOTO, "avatar.jpg", path))
                                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(context.contentResolver, "avatar", uri))
                                        Toast.makeText(context, context.ui("已复制"), Toast.LENGTH_SHORT).show()
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                    catch (_: Exception) { Toast.makeText(context, context.ui("复制失败"), Toast.LENGTH_SHORT).show() }
                                }
                            }) { Text(context.ui("复制头像")) }
                        FilledTonalButton({ menu = false; edit(true) }, enabled = enabled) { Text(context.ui("编辑姓名")) }
                        FilledTonalButton({ menu = false; username() }, enabled = enabled) { Text(context.ui("设置公开用户名")) }
                    }
                }
                if (!enabled) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Shortcut("设置照片", R.drawable.ic_menu_camera, enabled = enabled, click = photo)
                    Shortcut("编辑信息", R.drawable.ic_menu_edit, click = accountSettings)
                    Shortcut("设置", R.drawable.ic_settings) { client.showPanel(Panel.SETTINGS) }
                }
                Spacer(Modifier.height(14.dp))
                Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
                    Column {
                        ProfileField("姓名", me.name, enabled) { edit(true) }
                        if (phone.isNotBlank()) ProfilePhone(client, state.account, phone, enabled)
                        ProfileField("个人简介", me.bio, enabled && state.bioLoaded) { edit(false) }
                        ProfileField("用户名", if (handle.isEmpty()) "" else "@$handle", enabled, username)
                        if (handle.isNotEmpty()) ProfileField("个人链接", url, enabled, username)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProfileField(label: String, value: String, enabled: Boolean, edit: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = edit).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(ctx.ui(label), style = MaterialTheme.typography.labelMedium, color = colors.primary)
            Text(value.ifBlank { ctx.ui("未设置") }, style = MaterialTheme.typography.bodyLarge)
        }
        if (value.isNotBlank()) IconButton({
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(ctx.ui(label), value))
            Toast.makeText(ctx, ctx.ui("已复制"), Toast.LENGTH_SHORT).show()
        }) { Icon(painterResource(R.drawable.ic_profile_copy), ctx.ui("复制") + " · " + ctx.ui(label), tint = colors.onSurfaceVariant) }
    }
}

@Composable
private fun RowScope.Shortcut(label: String, icon: Int, destructive: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val source = pressSource()
    Surface(onClick = click, enabled = enabled, interactionSource = source, modifier = Modifier.weight(1f).pressMotion(source), shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh, contentColor = if (destructive) colors.error else colors.primary) {
        Column(Modifier.heightIn(min = 72.dp).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Icon(painterResource(icon), null, Modifier.size(24.dp))
            Text(LocalContext.current.ui(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PublicLink(handle: String, privateChat: Boolean, share: () -> Unit) {
    val context = LocalContext.current
    val url = "https://t.me/$handle"
    var qr by remember { mutableStateOf(false) }
    val value = if (privateChat) "@$handle" else url
    ListItem(headlineContent = { Text(value, color = MaterialTheme.colorScheme.primary) },
        supportingContent = { Text(context.ui(if (privateChat) "用户名" else "链接")) },
        trailingContent = { TextButton({ qr = true }) { Text(context.ui("二维码")) } },
        modifier = Modifier.clickable {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(value, value))
            Toast.makeText(context, context.ui("已复制"), Toast.LENGTH_SHORT).show()
        })
    if (qr) ProfileQr(url, { qr = false }, share)
}

@Composable
private fun ProfileQr(url: String, close: () -> Unit, share: () -> Unit) {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, url) {
        this.value = withContext(Dispatchers.Default) {
            val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 512, 512)
            val pixels = IntArray(512 * 512) { if (matrix[it % 512, it / 512]) android.graphics.Color.BLACK else -1 }
            Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888)
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(url) }, text = {
        image?.let { Image(it.asImageBitmap(), url, Modifier.fillMaxWidth().aspectRatio(1f)) }
    }, confirmButton = { TextButton(share) { Text(context.ui("分享")) } })
}

private data class Directory(val title: String, val kind: ProfileList?, val entries: List<ProfileEntry>?)

@Composable
internal fun PeerProfile(client: Client, pictures: Pictures, account: Int, initial: Chat, tag: String?, thumbs: Boolean,
                         close: () -> Unit, onJump: (Long) -> Unit, onMedia: (Message) -> Unit, onWeb: (String) -> Unit,
                         onBot: (BotProfile) -> Unit, onMenu: () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val chat = state.selected?.takeIf { it.id == initial.id && state.account == account } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val privateChat = chat.kind == ChatKind.PRIVATE
    val peer = state.peer?.takeIf { privateChat && it.id == (chat.peerId.takeIf { id -> id > 0 } ?: chat.id) }
    val bot = state.bot?.takeIf { privateChat }
    val isBot = bot != null || peer?.isBot == true
    val muted = chat.isMuted(state.mutedScopes)
    var info by remember { mutableStateOf(ProfileInfo()) }
    var directory by remember { mutableStateOf<Directory?>(null) }
    var editing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var pendingUrl by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf(tag != null) }
    var term by remember { mutableStateOf(tag.orEmpty()) }
    var tab by remember { mutableStateOf(SharedTab.ALL) }
    val grid = rememberLazyGridState()
    LaunchedEffect(chat.id) {
        if (tag == null) client.groupInfo(chat.id) { result -> scope.launch { info = result } }
    }
    fun notify(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun change(action: ProfileChange) {
        client.profileChange(chat.id, action) { error -> scope.launch {
            if (error != null) notify(error) else when (action) {
                is ProfileChange.Description -> info = info.copy(description = action.text)
                is ProfileChange.BlockBot -> info = info.copy(blocked = action.blocked)
                is ProfileChange.InviteBot -> notify(context.ui("已添加"))
            }
        } }
    }
    fun list(title: String, kind: ProfileList) {
        val request = Directory(title, kind, null)
        directory = request
        client.profileList(chat.id, kind) { entries, error -> scope.launch {
            if (directory !== request) return@launch
            if (error == null) directory = request.copy(entries = entries)
            else { directory = null; notify(error) }
        } }
    }
    val handle = info.username.ifBlank { peer?.username.orEmpty() }.ifBlank { bot?.username.orEmpty() }.removePrefix("@")
    fun share() {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "https://t.me/$handle")
        }, context.ui("分享")))
    }
    val description = info.description.ifBlank { bot?.description.orEmpty() }.ifBlank { peer?.bio.orEmpty() }
    val channel = chat.kind == ChatKind.CHANNEL
    val members = if (channel) "订阅者" else "成员"
    val kind = when { isBot -> "机器人"; privateChat -> "私聊"; channel -> "频道"; else -> "群组" }
    val conversation = state.conversationId
    val loaded = remember(account, chat.id, conversation) { mutableStateMapOf<SharedIndex, Boolean>() }
    var tagRows by remember(tag) { mutableStateOf<List<Message>?>(null) }
    LaunchedEffect(account, chat.id, conversation, tag) {
        if (tag != null) {
            client.searchChatMessages(chat.id, tag, 0L) { rows, _ -> scope.launch { tagRows = rows } }
            return@LaunchedEffect
        }
        if (chat.kind == ChatKind.SECRET) return@LaunchedEffect
        for (index in SharedIndex.entries) {
            client.loadShared(account, conversation, chat.id, index) { ok -> scope.launch { loaded[index] = ok } }
        }
    }
    val loading = if (tag != null) tagRows == null else chat.kind != ChatKind.SECRET && tab.indices.any { it !in loaded }
    val matches = remember(state.shared, tab, term, tagRows) {
        val query = term.trim()
        (tagRows ?: state.shared.values).filter { tab.accepts(it, query) }.sortedByDescending { it.id }
    }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
        Column(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = {
                    if (search && tag == null) { search = false; term = ""; tab = SharedTab.ALL } else close()
                }) { Icon(painterResource(R.drawable.ic_menu_revert), context.ui("返回")) }
                if (search) OutlinedTextField(term, { term = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(context.ui("搜索")) })
                else {
                    Spacer(Modifier.weight(1f))
                    Surface(shape = CircleShape, color = colors.surfaceContainerHigh) {
                        Row {
                            IconButton({ search = true; tab = SharedTab.ALL; scope.launch { grid.scrollToItem(0) } }) {
                                Icon(painterResource(R.drawable.ic_menu_search), context.ui("搜索"))
                            }
                            IconButton(onMenu) { Icon(painterResource(R.drawable.ic_chat_menu), context.ui("更多")) }
                        }
                    }
                }
            }
            MiniAudio(client, (context.applicationContext as NeroApp).transfers.player, account, close)
            LazyVerticalGrid(GridCells.Fixed(3), state = grid, horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!search) item(span = full) {
                    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Identity(pictures, account, peer?.avatar ?: chat.avatar, peer?.name?.ifBlank { chat.title } ?: chat.title,
                            context.ui(kind) + when {
                                state.memberCount > 0 -> " · ${state.memberCount} ${context.ui(members)}"
                                info.count > 0 -> " · ${info.count} ${context.ui(members)}"
                                else -> ""
                            } + if (chat.kind == ChatKind.GROUP && state.onlineCount > 0)
                                " · ${state.onlineCount} ${context.ui("在线")}" else "")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Shortcut("消息", R.drawable.ic_chats, click = close)
                            Shortcut(if (muted) "取消静音" else "静音",
                                if (muted) R.drawable.ic_notifications_off else R.drawable.ic_notifications) {
                                client.muteChat(chat, !muted)
                            }
                            if (handle.isNotBlank()) Shortcut("分享", R.drawable.ic_menu_send, click = ::share)
                            info.joined?.let { joined ->
                                val label = if (joined) "退出" else "加入"
                                Shortcut(label, if (joined) R.drawable.ic_menu_revert else R.drawable.ic_menu_add, joined) {
                                    confirm = context.ui(label) to { client.membership(chat.id, !joined); close() }
                                }
                            }
                            if (isBot) info.blocked?.let { blocked ->
                                val label = if (blocked) "解除屏蔽" else "停用"
                                Shortcut(label, R.drawable.ic_lock_lock, !blocked) {
                                    confirm = context.ui(label) to { change(ProfileChange.BlockBot(!blocked)) }
                                }
                            }
                        }
                        Surface(shape = MaterialTheme.shapes.large) {
                            Column {
                                if (info.canEdit) ProfileField("简介", description, true) { editing = true }
                                else if (description.isNotBlank()) SelectionContainer { Text(description, Modifier.padding(16.dp)) }
                                if (handle.isNotBlank()) PublicLink(handle, privateChat, ::share)
                                if (info.canList) {
                                    ActionRow(members, R.drawable.ic_people) { list(members, ProfileList.MEMBERS) }
                                    ActionRow("管理员", R.drawable.ic_menu_accounts) { list("管理员", ProfileList.ADMINS) }
                                }
                                if (peer != null && !isBot) ActionRow("发起秘密聊天", R.drawable.ic_lock_lock) {
                                    confirm = context.ui("发起秘密聊天") to { client.startSecret(peer); close() }
                                }
                                if (privateChat) ActionRow("共同群组", R.drawable.ic_people) { list("共同群组", ProfileList.COMMON) }
                                if (bot != null && (bot.hasMainWebApp || bot.menuUrl.isNotBlank() || bot.menuText.isNotBlank())) {
                                    ActionRow("打开机器人页面", R.drawable.ic_open_in_new) { onBot(bot) }
                                }
                                if (isBot && peer?.canJoinGroups == true) ActionRow("添加至群组或频道", R.drawable.ic_menu_add) {
                                    directory = Directory("添加至群组或频道", null, state.chats.filter {
                                        it.kind == ChatKind.GROUP || (it.kind == ChatKind.CHANNEL && it.adminCanPost)
                                    }.map { ProfileEntry(it.id, it.title) })
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            SharedTab.entries.forEach { choice ->
                                Tab(selected = tab == choice, onClick = { tab = choice }, modifier = Modifier.widthIn(min = 64.dp),
                                    selectedContentColor = colors.primary, unselectedContentColor = colors.onSurfaceVariant) {
                                    Text(context.ui(choice.title), Modifier.padding(12.dp))
                                    if (choice == tab) Box(Modifier.size(28.dp, 3.dp).background(colors.primary, CircleShape))
                                }
                            }
                        }
                    }
                }
                if (matches.isEmpty() && loading) item(span = full) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (matches.isEmpty() && !loading) item(span = full) {
                    Text(context.ui(if (tab.indices.any { loaded[it] == false }) "加载失败" else "没有匹配的消息"), Modifier.padding(20.dp), textAlign = TextAlign.Center)
                }
                if (tab == SharedTab.MEDIA) items(matches, key = { it.id }) { message ->
                    val media = message.attachment!!
                    val file = if (thumbs && !media.spoiler && !message.selfDestruct) media.previewId else 0
                    Box(Modifier.aspectRatio(1f).background(colors.surfaceContainerHigh).combinedClickable(
                        onLongClick = { onJump(message.id) }, onClick = {
                            if (message.shareable && !media.spoiler && !message.selfDestruct) onMedia(message) else onJump(message.id)
                        })) {
                        Picture(pictures, account, file, 320, Modifier.fillMaxSize()) {
                            Icon(painterResource(R.drawable.ic_menu_gallery), context.ui("媒体"))
                        }
                        if (media.kind == MediaKind.VIDEO) Icon(painterResource(R.drawable.ic_media_play), context.ui("视频"),
                            Modifier.align(Alignment.BottomStart).padding(6.dp).background(colors.surface, CircleShape))
                    }
                } else items(matches, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { message ->
                    val attachment = message.attachment
                    val audio = attachment?.takeIf { it.kind == MediaKind.AUDIO || it.kind == MediaKind.VOICE }
                    val urls = if (tab == SharedTab.LINKS || (tab == SharedTab.ALL && attachment == null)) message.webLinks() else emptyList()
                    fun activate(link: MessageLink) {
                        if (link.hidden) pendingUrl = link.url else onWeb(link.url)
                    }
                    val row = Modifier.combinedClickable(onLongClick = { onJump(message.id) }, onClick = {
                        when {
                            urls.size == 1 -> activate(urls.first())
                            attachment != null && message.shareable && !message.selfDestruct && !attachment.spoiler -> onMedia(message)
                            else -> onJump(message.id)
                        }
                    })
                    ListItem(headlineContent = {
                        Column {
                            if (attachment != null && tab == SharedTab.ALL) {
                                val details = listOf(context.pinKind(attachment.kind), attachment.formatLabel(),
                                    if (attachment.bytes > 0) android.text.format.Formatter.formatShortFileSize(context, attachment.bytes) else "")
                                Text(details.filter { it.isNotBlank() }.joinToString(" · "), color = colors.primary,
                                    style = MaterialTheme.typography.labelLarge)
                            }
                            val title = message.sharedTitle()
                            if (title.isNotBlank() || tab != SharedTab.ALL) {
                                Text(title.ifBlank { attachment?.let { context.pinKind(it.kind) } ?: context.ui("消息") },
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }, leadingContent = if (attachment != null && thumbs && attachment.previewId > 0 &&
                        !attachment.spoiler && !message.selfDestruct) ({
                        Picture(pictures, account, attachment.previewId, 160, Modifier.size(60.dp).clip(MaterialTheme.shapes.small)) {
                            Icon(painterResource(R.drawable.ic_menu_gallery), null)
                        }
                    }) else if (audio == null) null else ({
                        Icon(painterResource(if (audio.kind == MediaKind.AUDIO) R.drawable.ic_audio else R.drawable.ic_media_play),
                            context.ui("播放"), Modifier.size(44.dp).background(colors.primary, CircleShape).padding(9.dp),
                            tint = colors.onPrimary)
                    }), supportingContent = {
                        Column {
                            urls.forEach { link ->
                                Text(link.url, Modifier.fillMaxWidth().combinedClickable(onLongClick = { onJump(message.id) },
                                    onClick = { activate(link) }).heightIn(min = 48.dp).padding(vertical = 12.dp), color = colors.primary)
                            }
                            Text(message.sender + "  " + android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", message.date * 1000L))
                        }
                    }, modifier = row)
                }
            }
        }
    }
    pendingUrl?.let { url ->
        AlertDialog(onDismissRequest = { pendingUrl = null }, text = { Text(url) }, confirmButton = {
            TextButton({ pendingUrl = null; onWeb(url) }) { Text(context.ui("打开")) }
        }, dismissButton = { TextButton({ pendingUrl = null }) { Text(context.ui("取消")) } })
    }
    if (editing) {
        var text by remember { mutableStateOf(info.description) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(context.ui("编辑简介")) },
            text = { OutlinedTextField(text, { text = it }) }, confirmButton = {
                TextButton({ editing = false; change(ProfileChange.Description(text)) }) { Text(context.ui("保存")) }
            }, dismissButton = { TextButton({ editing = false }) { Text(context.ui("取消")) } })
    }
    directory?.let { page ->
        AlertDialog(onDismissRequest = { directory = null }, title = { Text(context.ui(page.title)) }, text = {
            val entries = page.entries
            if (entries == null) CircularProgressIndicator() else if (entries.isEmpty()) Text(context.ui("暂无数据"))
            else LazyColumn { items(entries.size) { index ->
                val entry = entries[index]
                ListItem(headlineContent = { Text(entry.name) }, modifier = Modifier.clickable {
                    directory = null
                    when (page.kind) {
                        null -> confirm = context.ui(page.title) + " · " + entry.name to { change(ProfileChange.InviteBot(entry.id)) }
                        ProfileList.COMMON -> { close(); client.openForward(entry.id, 0, 0) }
                        else -> { close(); client.openForward(0, 0, entry.id) }
                    }
                })
            } }
        }, confirmButton = { TextButton({ directory = null }) { Text(context.ui("返回")) } })
    }
    confirm?.let { (title, action) ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) }, text = { Text(chat.title) },
            confirmButton = { TextButton({ confirm = null; action() }) { Text(context.ui("确定")) } },
            dismissButton = { TextButton({ confirm = null }) { Text(context.ui("取消")) } })
    }
}
