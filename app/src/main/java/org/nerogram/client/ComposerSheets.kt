package org.nerogram.client

import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp



@Composable
internal fun ReplyPanel(message: Message, close: () -> Unit, send: (String) -> Unit) {
    val context = LocalContext.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    var text by remember(message.id) { mutableStateOf("") }
    BackHandler { close() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(context.ui("回复") + " · " + message.text.ifBlank { message.sender }, Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                TextButton(close) { Text(context.ui("取消")) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrivateInput(message.selfDestruct || !message.shareable) {
                    OutlinedTextField(text, { text = it }, Modifier.weight(1f).focusRequester(focus),
                        placeholder = { Text(context.ui("输入回复…")) }, maxLines = 4, shape = MaterialTheme.shapes.extraLarge)
                }
                FilledTonalButton({ send(text) }, Modifier.padding(start = 6.dp), enabled = text.isNotBlank()) {
                    Text(context.ui("发送"))
                }
            }
        }
    }
    LaunchedEffect(message.id) { focus.requestFocus() }
}

internal data class ButtonMenu(val title: String, val items: List<String>, val destructive: Int = -1,
    val selected: Int? = null, val choose: (Int) -> Unit)

@Composable
internal fun ActionButtons(menu: ButtonMenu, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    BackHandler { close() }
    Surface(color = colors.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(menu.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(close) { Text(context.ui("取消")) }
            }
            key(menu) {
                LazyVerticalGrid(GridCells.Adaptive(132.dp), Modifier.fillMaxWidth().heightIn(max = 220.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)) {
                    items(menu.items.size) { index ->
                        val danger = index == menu.destructive
                        val active = index == menu.selected
                        FilledTonalButton(onClick = { close(); menu.choose(index) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                            contentPadding = PaddingValues(10.dp, 8.dp), colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = when { danger -> colors.errorContainer; active -> colors.primary; else -> colors.secondaryContainer },
                                contentColor = when { danger -> colors.onErrorContainer; active -> colors.onPrimary; else -> colors.onSecondaryContainer })) {
                            Text((if (active) "✓  " else "") + menu.items[index], maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
