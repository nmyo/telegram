package org.nerogram.client

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup as MenuPopup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

private val cardShape = RoundedCornerShape(22.dp)

@Composable
internal fun FloatingPanel(close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.pageEntrance(Unit, popup = true).padding(12.dp).widthIn(max = 520.dp).fillMaxWidth(), shape = cardShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp, content = content)
    }
}

internal data class ButtonMenu(val title: String, val items: List<String>, val destructive: Int = -1,
    val selected: Int? = null, val icons: List<Int> = emptyList(), val submenu: Int = -1,
    val choose: (Int) -> Unit)

internal class MenuPosition(private val point: IntOffset?, private val gap: Int, private val row: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                                   popupContentSize: IntSize): IntOffset {
        val end = windowSize.width - popupContentSize.width - gap
        val bottom = windowSize.height - popupContentSize.height - gap
        val x = point?.let { if (it.x < windowSize.width / 2) it.x - row / 2 else it.x + row / 2 - popupContentSize.width }
            ?: if (layoutDirection == LayoutDirection.Ltr) end else gap
        return IntOffset(x.coerceIn(gap, maxOf(gap, end)), ((point?.y ?: 0) - row / 2).coerceIn(gap, maxOf(gap, bottom)))
    }
}

@Composable
internal fun ActionButtons(menu: ButtonMenu, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val host = LocalContext.current as? MainActivity
    val point = remember { host?.menuAnchor }
    val density = LocalDensity.current
    val provider = remember(point, density) { with(density) { MenuPosition(point, 8.dp.roundToPx(), 56.dp.roundToPx()) } }
    MenuPopup(provider, close, properties = PopupProperties(focusable = true)) {
        Surface(Modifier.pageEntrance(menu, popup = true).padding(vertical = 4.dp).width(if (menu.icons.isEmpty()) 280.dp else 206.dp)
            .semantics { paneTitle = menu.title }, shape = RoundedCornerShape(16.dp),
            color = colors.surfaceContainerLow.copy(alpha = .96f), shadowElevation = 8.dp) {
            LazyColumn(Modifier.heightIn(max = 480.dp), contentPadding = PaddingValues(vertical = 5.dp)) {
                if (menu.icons.isEmpty()) item {
                    Text(menu.title, Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                }
                items(menu.items.size) { index ->
                    val active = index == menu.selected
                    val tint = when {
                        index == menu.destructive -> colors.error
                        active -> colors.primary
                        else -> colors.onSurface
                    }
                    Row(Modifier.fillMaxWidth().clickable { close(); menu.choose(index) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        menu.icons.getOrNull(index)?.let { Icon(painterResource(it), null, Modifier.size(23.dp), tint) }
                        Text(menu.items[index], Modifier.weight(1f), color = tint, style = MaterialTheme.typography.bodyLarge)
                        if (active) Text("✓", color = tint)
                        if (index == menu.submenu) Icon(painterResource(R.drawable.ic_settings_next), null)
                    }
                    if (index == menu.submenu) HorizontalDivider(thickness = 6.dp, color = colors.onSurface.copy(alpha = .06f))
                }
            }
        }
    }
}
