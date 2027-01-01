package org.nerogram.client

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

internal enum class FolderAction(val title: String, val icon: Int) {
    REORDER("重新排序", R.drawable.ic_menu_sort_by_size), EDIT("编辑文件夹", R.drawable.ic_menu_edit),
    MUTE("全部静音", R.drawable.ic_notifications_off), UNREAD("显示未读", R.drawable.ic_chats),
    DELETE("删除文件夹", R.drawable.ic_menu_delete)
}

private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                                   popupContentSize: IntSize) = IntOffset.Zero
}

@Composable
internal fun FolderPopup(folder: ChatFolder, origin: IntOffset, width: Int, unread: Boolean, motion: Boolean,
                         dismiss: () -> Unit, select: (FolderAction) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val view = androidx.compose.ui.platform.LocalView.current
    val frame = android.graphics.Rect().also { view.getWindowVisibleDisplayFrame(it) }
    val actions = FolderAction.entries.filter { folder.id != 0 || it == FolderAction.REORDER || it == FolderAction.UNREAD }
    var closing by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<FolderAction?>(null) }
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(closing) {
        if (motion) progress.animateTo(if (closing) 0f else 1f, tween(if (closing) 100 else 160))
        if (closing) { dismiss(); choice?.let(select) }
    }
    Popup(WindowOrigin, { closing = true }, PopupProperties(focusable = true)) {
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value }
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .36f))
            .clickable(remember { MutableInteractionSource() }, indication = null) { closing = true }) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val x = with(density) { (origin.x - frame.left).toDp() }
            val y = with(density) { (origin.y - frame.top).toDp() }
            val tab = with(density) { width.toDp() }.coerceAtMost(maxWidth)
            val menu = 184.dp.coerceAtMost(maxWidth - 16.dp)
            val top = (y + 46.dp).coerceIn(0.dp, (maxHeight - 112.dp).coerceAtLeast(0.dp))
            Box(Modifier.offset(x.coerceIn(0.dp, maxWidth - tab), y + 5.dp).size(tab, 36.dp)
                .background(colors.surface, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                Text(if (folder.id == 0) context.ui("全部") else folder.title, color = colors.primary,
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Surface(Modifier.offset((x - 4.dp).coerceIn(8.dp, maxWidth - menu - 8.dp), top)
                .width(menu).heightIn(max = maxHeight - top - 8.dp).graphicsLayer {
                    transformOrigin = TransformOrigin(.2f, 0f)
                    scaleX = .88f + .12f * progress.value
                    scaleY = scaleX
                }, shape = RoundedCornerShape(14.dp), shadowElevation = 6.dp) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    actions.forEach { action ->
                        val tint = if (action == FolderAction.DELETE) colors.error else colors.onSurface
                        Row(Modifier.fillMaxWidth().clickable(enabled = !closing) { choice = action; closing = true }
                            .heightIn(min = 50.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(action.icon), null, Modifier.size(24.dp), tint = tint)
                            Spacer(Modifier.width(18.dp))
                            Text(context.ui(if (action == FolderAction.UNREAD && unread) "显示全部" else action.title), color = tint)
                        }
                    }
                }
            }
        }
    }
}
