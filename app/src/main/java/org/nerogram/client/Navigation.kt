package org.nerogram.client

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import org.nerogram.client.ui.contacts.contactInitial
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun Picture(pictures: Pictures, account: Int, file: Int, edge: Int, modifier: Modifier,
                     crop: Boolean = true, alternate: Int = 0, fallback: @Composable () -> Unit) {
    key(account, file, edge, alternate) {
        val bitmap by produceState<Bitmap?>(null) {
            value = pictures.load(file, edge) ?: if (alternate > 0 && alternate != file) pictures.load(alternate, edge) else null
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            val loaded = bitmap
            if (loaded == null) fallback() else Image(loaded.asImageBitmap(), null, Modifier.fillMaxSize(),
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
        }
    }
}

private val destinations = listOf(
    Triple(Panel.CHATS, "消息", R.drawable.ic_chats to R.drawable.ic_chats_filled),
    Triple(Panel.SETTINGS, "设置", R.drawable.ic_settings to R.drawable.ic_settings_filled),
    Triple(Panel.PROFILE, "个人资料", R.drawable.ic_menu_myplaces to R.drawable.ic_menu_myplaces)
)

@Composable
internal fun MainNavigation(current: Panel, client: Client, pictures: Pictures, account: Int, avatar: Int, unread: Int) {
    val colors = MaterialTheme.colorScheme
    BottomPill(tab = destinations.indexOfFirst { it.first == current }) {
        destinations.forEach { (panel, label, icons) ->
            val selected = current == panel
            val tint = actionColor(if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
            Column(Modifier.weight(1f).heightIn(min = 54.dp).clip(CircleShape)
                .selectable(selected, role = Role.Tab) { if (!selected) client.showPanel(panel) }
                .padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                val icon = if (selected) icons.second else icons.first
                if (panel == Panel.PROFILE) {
                    Picture(pictures, account, avatar, 128,
                        Modifier.size(22.dp).clip(CircleShape)) { Icon(painterResource(icon), null, tint = tint) }
                } else if (panel == Panel.CHATS && unread > 0) {
                    Box(Modifier.size(22.dp)) {
                        Icon(painterResource(icon), null, Modifier.fillMaxSize(), tint)
                        Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                            .offset(x = 12.dp, y = (-3).dp).heightIn(min = 18.dp).widthIn(min = 18.dp)
                            .background(Color(0xFF168CDE), CircleShape)
                            .border(1.dp, if (selected) colors.secondaryContainer else colors.surfaceContainerHigh, CircleShape)
                            .padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                            Text(if (unread > 99) "99+" else unread.toString(),
                                color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                        }
                    }
                } else Icon(painterResource(icon), null, Modifier.size(22.dp), tint)
                Text(LocalContext.current.ui(label), color = tint, style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun BottomPill(tab: Int = -1, content: @Composable RowScope.() -> Unit) {
    val tabs = tab >= 0
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.wrapContentWidth(Alignment.CenterHorizontally).padding(horizontal = 8.dp)
            .then(if (tabs) Modifier.fillMaxWidth(.74f).wrapContentWidth().widthIn(max = 288.dp)
                else Modifier.fillMaxWidth(.90f)), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().padding(vertical = if (tabs) 2.dp else 6.dp)
                .background(colors.surfaceContainerHigh, CircleShape))
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = if (tabs) 4.dp else 0.dp)
                .then(if (tabs) Modifier.selectableGroup().tabHighlight(tab) else Modifier), content = content)
        }
    }
}

@Composable
private fun Modifier.tabHighlight(tab: Int): Modifier {
    val position = animateFloatAsState(tab.toFloat(), tween(if (LocalContext.current.motionEnabled()) 210 else 0), label = "tab")
    val color = MaterialTheme.colorScheme.secondaryContainer
    return drawBehind {
        val width = size.width / destinations.size
        val x = position.value * width
        drawRoundRect(color, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width - x else x, 0f),
            Size(width, size.height), CornerRadius(size.height / 2))
    }
}

@Composable
private fun RowScope.BottomAction(label: String, highlighted: Boolean, interaction: Modifier,
    icon: @Composable (Color) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = actionColor(if (highlighted) colors.onSecondaryContainer else colors.onSurfaceVariant)
    // Keep the full touch target while matching the single-line composer silhouette.
    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).then(interaction),
        contentAlignment = Alignment.Center) {
        Box(Modifier.matchParentSize().padding(vertical = 8.dp).background(
            actionColor(if (highlighted) colors.secondaryContainer else Color.Transparent), CircleShape))
        Row(Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            icon(tint)
            Text(LocalContext.current.ui(label), Modifier.weight(1f, fill = false), color = tint,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationBar(client: Client, id: Long, pictures: Pictures, back: () -> Unit,
    preview: (Int, String) -> Unit, details: (Chat) -> Unit, menu: () -> Unit, endSecret: () -> Unit) {
    val state by client.state.collectAsStateWithLifecycle()
    val chat = state.selected?.takeIf { it.id == id } ?: return
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val subtitle = state.typing.values.firstOrNull() ?: when {
        chat.kind == ChatKind.CHANNEL && state.memberCount > 0 -> "${state.memberCount} ${ctx.ui("订阅者")}"
        chat.kind == ChatKind.GROUP && state.memberCount > 0 -> "${state.memberCount} ${ctx.ui("成员")}" +
            if (state.onlineCount > 0) " · ${state.onlineCount} ${ctx.ui("在线")}" else ""
        else -> ctx.ui(when (chat.kind) {
        ChatKind.SECRET -> "秘密聊天"
        ChatKind.GROUP -> "群组"
        ChatKind.CHANNEL -> "频道"
        else -> "私聊"
        })
    }
    TopAppBar(windowInsets = WindowInsets(0,0,0,0), navigationIcon = {
        IconButton(back) { Icon(painterResource(R.drawable.ic_menu_revert), ctx.ui("返回")) }
    }, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val avatar = chat.avatar
            Picture(pictures, state.account, avatar?.small ?: 0, 256,
                Modifier.size(48.dp).clip(CircleShape).clickable {
                    if (avatar != null) preview(avatar.big, chat.title) else details(chat)
                }.padding(4.dp).clip(CircleShape).background(colors.secondaryContainer), alternate = avatar?.big ?: 0) {
                Text(contactInitial(chat.title), color = colors.onSecondaryContainer)
            }
            Column(Modifier.weight(1f).clickable { details(chat) }.heightIn(min = 48.dp).padding(start = 8.dp),
                verticalArrangement = Arrangement.Center) {
                Text(chat.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }, actions = {
        if (chat.kind != ChatKind.SECRET) IconButton(menu) { Icon(painterResource(R.drawable.ic_chat_menu), ctx.ui("更多")) }
        else if (chat.secretState != SecretState.CLOSED) TextButton(endSecret) { Text(ctx.ui("结束")) }
    })
}

@Composable
internal fun ChannelMute(client: Client, id: Long) {
    val state by client.state.collectAsStateWithLifecycle()
    val chat = state.selected?.takeIf { it.id == id && it.kind == ChatKind.CHANNEL && !it.canSend } ?: return
    val muted = chat.isMuted(state.mutedScopes)
    BottomPill {
        BottomAction(if (muted) "取消静音" else "静音", muted, Modifier.clickable(role = Role.Button) {
            client.muteChat(chat, !muted)
        }) { tint ->
            Icon(painterResource(if (muted) R.drawable.ic_notifications_off else R.drawable.ic_notifications),
                null, Modifier.size(22.dp), tint)
        }
    }
}
